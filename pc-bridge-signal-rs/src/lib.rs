//! Thin JNI wrapper around presage (Whisperfish, AGPL-3.0-only) for KeyLine's
//! on-device Signal linked-device bridge.
//!
//! Security invariants:
//! - Stored with presage-store-sqlite's bundled SQLCipher (encrypted database file)
//!   using a 32-byte random key stored in KeyLine's Android Keystore-backed EncryptedBridgeStore.
//! - Zero logging of keys, UUIDs, phone numbers, QR payloads, or message bodies.
//! - Tor: presage 81815abf and libsignal-service e4b545d build their reqwest client with no proxy
//!   (libsignal-service src/push_service/mod.rs, PushService::new) and expose no proxy setting.
//!   HTTP, the websocket (same client) and CDN attachment transfers therefore cannot be pointed at
//!   a SOCKS proxy. KeyLine refuses to connect Signal while Tor is on (SignalConnector, Kotlin side).

use std::collections::HashMap;
use std::sync::{Arc, Mutex, OnceLock};
use std::time::{SystemTime, UNIX_EPOCH};

use base64::Engine as _;
use futures::channel::oneshot;
use futures::{StreamExt, pin_mut};
use jni::JNIEnv;
use jni::JavaVM;
use jni::objects::{GlobalRef, JByteArray, JClass, JObject, JString, JValue};
use jni::sys::{jboolean, jint, jlong, jstring};
use presage::libsignal_service::configuration::SignalServers;
use presage::libsignal_service::content::{Content, ContentBody, DataMessage, ReceiptMessage};
use presage::libsignal_service::proto::attachment_pointer;
use presage::libsignal_service::protocol::ServiceId;
use presage::libsignal_service::sender::AttachmentSpec;
use presage::manager::Registered;
use presage::model::identity::OnNewIdentity;
use presage::model::messages::Received;
use presage::Manager;
use presage_store_sqlite::SqliteStore;
use serde_json::json;
use tokio::sync::Mutex as AsyncMutex;
use tokio::task::JoinHandle;
use uuid::Uuid;

struct SignalSession {
    db_path: String,
    passphrase_hex: String,
    // Kept so the JNI signature stays the same. Not used: see the Tor note at the top.
    #[allow(dead_code)]
    proxy_url: String,
    manager: Arc<AsyncMutex<Option<Manager<SqliteStore, Registered>>>>,
    bg_task: Mutex<Option<JoinHandle<()>>>,
    jvm: Option<JavaVM>,
    callback: Option<GlobalRef>,
}

impl SignalSession {
    fn emit(&self, payload: serde_json::Value) {
        let (Some(jvm), Some(cb)) = (&self.jvm, &self.callback) else {
            return;
        };
        if let Ok(mut env) = jvm.attach_current_thread() {
            if let Ok(jstr) = env.new_string(payload.to_string()) {
                let _ = env.call_method(
                    cb.as_obj(),
                    "onEventJson",
                    "(Ljava/lang/String;)V",
                    &[JValue::Object(&JObject::from(jstr))],
                );
            }
        }
    }
}

// presage futures are not Send (they hold thread-local RNGs and store trait objects),
// so all async work runs on one thread with a current-thread runtime and a LocalSet.
type LocalJob = Box<dyn FnOnce() + Send>;

fn local_jobs() -> &'static tokio::sync::mpsc::UnboundedSender<LocalJob> {
    static TX: OnceLock<tokio::sync::mpsc::UnboundedSender<LocalJob>> = OnceLock::new();
    TX.get_or_init(|| {
        let (tx, mut rx) = tokio::sync::mpsc::unbounded_channel::<LocalJob>();
        std::thread::Builder::new()
            .name("klsignal".into())
            .spawn(move || {
                let rt = tokio::runtime::Builder::new_current_thread()
                    .enable_all()
                    .build()
                    .expect("tokio runtime");
                let local = tokio::task::LocalSet::new();
                local.block_on(&rt, async move {
                    while let Some(job) = rx.recv().await {
                        job();
                    }
                });
            })
            .expect("klsignal thread");
        tx
    })
}

fn spawn_local_task<F, Fut>(make: F) -> JoinHandle<()>
where
    F: FnOnce() -> Fut + Send + 'static,
    Fut: std::future::Future<Output = ()> + 'static,
{
    let (tx, rx) = std::sync::mpsc::channel();
    local_jobs()
        .send(Box::new(move || {
            let handle = tokio::task::spawn_local(make());
            let _ = tx.send(handle);
        }))
        .expect("klsignal thread stopped");
    rx.recv().expect("klsignal task start")
}

fn block_on_local<F, Fut, T>(make: F) -> T
where
    F: FnOnce() -> Fut + Send + 'static,
    Fut: std::future::Future<Output = T> + 'static,
    T: Send + 'static,
{
    let (tx, rx) = std::sync::mpsc::channel();
    local_jobs()
        .send(Box::new(move || {
            tokio::task::spawn_local(async move {
                let _ = tx.send(make().await);
            });
        }))
        .expect("klsignal thread stopped");
    rx.recv().expect("klsignal task result")
}

fn sessions() -> &'static Mutex<HashMap<i64, Arc<SignalSession>>> {
    static MAP: OnceLock<Mutex<HashMap<i64, Arc<SignalSession>>>> = OnceLock::new();
    MAP.get_or_init(|| Mutex::new(HashMap::new()))
}

fn next_handle() -> i64 {
    static NEXT: std::sync::atomic::AtomicI64 = std::sync::atomic::AtomicI64::new(1);
    NEXT.fetch_add(1, std::sync::atomic::Ordering::SeqCst)
}

fn now_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

/// Pure-Rust helper tested by cargo test: opens an encrypted SQLCipher presage store with a 32-byte key.
pub async fn open_encrypted_store(
    db_path: &str,
    db_key: &[u8],
) -> Result<SqliteStore, String> {
    if db_path.trim().is_empty() {
        return Err("empty db path".into());
    }
    if db_key.len() != 32 {
        return Err("db key must be 32 bytes".into());
    }
    let hex_key = hex::encode(db_key);
    let url = if db_path.starts_with("sqlite:") {
        db_path.to_string()
    } else {
        format!("sqlite://{db_path}")
    };
    SqliteStore::open_with_passphrase(&url, Some(&hex_key), OnNewIdentity::Trust)
        .await
        .map_err(|e| format!("open sqlcipher store: {e}"))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_pc_android_bridges_signal_SignalNative_nativeOpen(
    mut env: JNIEnv,
    _cls: JClass,
    db_path: JString,
    db_key: JByteArray,
    proxy_url: JString,
    callback: JObject,
) -> jlong {
    let Ok(path_str) = env.get_string(&db_path).map(|s| s.to_string_lossy().into_owned()) else {
        return 0;
    };
    let Ok(key_bytes) = env.convert_byte_array(&db_key) else {
        return 0;
    };
    if key_bytes.len() != 32 {
        return 0;
    }
    let proxy_str = env
        .get_string(&proxy_url)
        .map(|s| s.to_string_lossy().into_owned())
        .unwrap_or_default();
    let jvm = env.get_java_vm().ok();
    let cb_ref = env.new_global_ref(callback).ok();

    let session = Arc::new(SignalSession {
        db_path: path_str,
        passphrase_hex: hex::encode(key_bytes),
        proxy_url: proxy_str,
        manager: Arc::new(AsyncMutex::new(None)),
        bg_task: Mutex::new(None),
        jvm,
        callback: cb_ref,
    });
    let id = next_handle();
    if let Ok(mut map) = sessions().lock() {
        map.insert(id, session);
    }
    id
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_pc_android_bridges_signal_SignalNative_nativeStartQrPairing(
    mut env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    device_name: JString,
) -> jboolean {
    let Some(session) = sessions().lock().ok().and_then(|m| m.get(&handle).cloned()) else {
        return 0;
    };
    let dev_name = env
        .get_string(&device_name)
        .map(|s| s.to_string_lossy().into_owned())
        .unwrap_or_else(|_| "KeyLine".into());

    let sess = session.clone();
    let task = spawn_local_task(move || async move {
        let url = format!("sqlite://{}", sess.db_path);
        let store = match SqliteStore::open_with_passphrase(
            &url,
            Some(&sess.passphrase_hex),
            OnNewIdentity::Trust,
        )
        .await
        {
            Ok(s) => s,
            Err(_) => {
                sess.emit(json!({"type": "pair_error", "message": "Could not open Signal store."}));
                return;
            }
        };

        let (tx, rx) = oneshot::channel::<url::Url>();
        let sess_qr = sess.clone();
        let qr_task = tokio::task::spawn_local(async move {
            if let Ok(link_url) = rx.await {
                sess_qr.emit(json!({
                    "type": "qr",
                    "code": link_url.to_string(),
                    "timeoutSec": 180
                }));
            }
        });

        match Manager::link_secondary_device(store, SignalServers::Production, dev_name, tx).await {
            Ok(mgr) => {
                let _ = qr_task.await;
                let own_id = mgr.registration_data().service_ids.aci.to_string();
                {
                    let mut guard = sess.manager.lock().await;
                    *guard = Some(mgr);
                }
                sess.emit(json!({"type": "pair_success", "id": own_id}));
                sess.emit(json!({"type": "connected"}));
                run_receive_loop(sess).await;
            }
            Err(_) => {
                qr_task.abort();
                sess.emit(json!({"type": "pair_error", "message": "Could not link Signal."}));
            }
        }
    });

    if let Ok(mut bg) = session.bg_task.lock() {
        if let Some(old) = bg.take() {
            old.abort();
        }
        *bg = Some(task);
    }
    1
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_pc_android_bridges_signal_SignalNative_nativeConnect(
    _env: JNIEnv,
    _cls: JClass,
    handle: jlong,
) -> jboolean {
    let Some(session) = sessions().lock().ok().and_then(|m| m.get(&handle).cloned()) else {
        return 0;
    };
    let sess = session.clone();
    let task = spawn_local_task(move || async move {
        let url = format!("sqlite://{}", sess.db_path);
        let store = match SqliteStore::open_with_passphrase(
            &url,
            Some(&sess.passphrase_hex),
            OnNewIdentity::Trust,
        )
        .await
        {
            Ok(s) => s,
            Err(_) => {
                sess.emit(json!({"type": "error", "message": "Could not open Signal store."}));
                return;
            }
        };
        match Manager::load_registered(store).await {
            Ok(mgr) => {
                {
                    let mut guard = sess.manager.lock().await;
                    *guard = Some(mgr);
                }
                sess.emit(json!({"type": "connected"}));
                run_receive_loop(sess).await;
            }
            Err(_) => {
                sess.emit(json!({"type": "logged_out", "reason": "Signal is not linked on this phone."}));
            }
        }
    });
    if let Ok(mut bg) = session.bg_task.lock() {
        if let Some(old) = bg.take() {
            old.abort();
        }
        *bg = Some(task);
    }
    1
}

async fn run_receive_loop(sess: Arc<SignalSession>) {
    let mgr_opt = {
        let guard = sess.manager.lock().await;
        guard.clone()
    };
    let Some(mut mgr) = mgr_opt else { return };
    let Ok(stream) = mgr.receive_messages().await else {
        sess.emit(json!({"type": "error", "message": "Could not connect to Signal."}));
        return;
    };
    pin_mut!(stream);
    while let Some(item) = stream.next().await {
        if let Received::Content(content) = item {
            handle_received_content(&sess, &mgr, *content).await;
        }
    }
    sess.emit(json!({"type": "disconnected"}));
}

async fn handle_received_content(
    sess: &SignalSession,
    mgr: &Manager<SqliteStore, Registered>,
    content: Content,
) {
    let sender = content.metadata.sender.raw_uuid().to_string();
    let ts = content.metadata.client_timestamp.timestamp_millis().max(0) as u64;
    match content.body {
        ContentBody::DataMessage(dm) => {
            let is_group = dm.group_v2.is_some();
            let chat_id = if let Some(ref g) = dm.group_v2 {
                g.master_key
                    .as_ref()
                    .map(|k| format!("group:{}", hex::encode(k)))
                    .unwrap_or_else(|| sender.clone())
            } else {
                sender.clone()
            };
            let mut media_kind = "none";
            let mut media_mime = String::new();
            let mut media_b64 = String::new();
            if let Some(att) = dm.attachments.first() {
                let ct = att.content_type.clone().unwrap_or_default();
                let flags = att.flags.unwrap_or(0);
                let is_voice = (flags & (attachment_pointer::Flags::VoiceMessage as u32)) != 0
                    || ct.starts_with("audio/");
                if is_voice {
                    media_kind = "voice";
                } else if ct.starts_with("image/") {
                    media_kind = "image";
                }
                media_mime = ct;
                if media_kind != "none" {
                    if let Ok(bytes) = mgr.get_attachment(att).await {
                        media_b64 = base64::engine::general_purpose::STANDARD.encode(bytes);
                    }
                }
            }
            let body = dm.body.unwrap_or_default();
            if body.is_empty() && media_kind == "none" {
                return;
            }
            sess.emit(json!({
                "type": "message",
                "id": format!("sig-{ts}"),
                "chatId": chat_id,
                "senderId": sender,
                "isFromMe": false,
                "isGroup": is_group,
                "timestampMs": ts,
                "body": body,
                "mediaKind": media_kind,
                "mediaMimeType": media_mime,
                "mediaB64": media_b64,
            }));
        }
        ContentBody::ReceiptMessage(rm) => {
            let status = match rm.r#type {
                Some(t) if t == presage::libsignal_service::proto::receipt_message::Type::Read as i32 => "READ",
                Some(t) if t == presage::libsignal_service::proto::receipt_message::Type::Delivery as i32 => "DELIVERED",
                _ => return,
            };
            let ids: Vec<String> = rm.timestamp.iter().map(|t| format!("sig-{t}")).collect();
            if !ids.is_empty() {
                sess.emit(json!({
                    "type": "receipt",
                    "chatId": sender,
                    "status": status,
                    "messageIds": ids,
                }));
            }
        }
        _ => {}
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_pc_android_bridges_signal_SignalNative_nativeSendText(
    mut env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    recipient_id: JString,
    is_group: jboolean,
    text: JString,
) -> jstring {
    let Some(session) = sessions().lock().ok().and_then(|m| m.get(&handle).cloned()) else {
        return std::ptr::null_mut();
    };
    let Ok(recip) = env.get_string(&recipient_id).map(|s| s.to_string_lossy().into_owned()) else {
        return std::ptr::null_mut();
    };
    let Ok(body_str) = env.get_string(&text).map(|s| s.to_string_lossy().into_owned()) else {
        return std::ptr::null_mut();
    };
    let ts = now_ms();
    let res: Result<serde_json::Value, String> = block_on_local(move || async move {
        let mut guard = session.manager.lock().await;
        let mgr = guard.as_mut().ok_or_else(|| "Signal is not connected.".to_string())?;
        let dm = DataMessage {
            body: Some(body_str),
            timestamp: Some(ts),
            ..Default::default()
        };
        if is_group != 0 || recip.starts_with("group:") {
            let key_hex = recip.strip_prefix("group:").unwrap_or(&recip);
            let master_key = hex::decode(key_hex).map_err(|_| "Invalid group ID.".to_string())?;
            mgr.send_message_to_group(&master_key, dm, ts)
                .await
                .map_err(|_| "Could not send Signal group message.".to_string())?;
        } else {
            let recipient = parse_recipient(&recip)?;
            mgr.send_message(recipient, dm, ts)
                .await
                .map_err(|_| "Could not send Signal message.".to_string())?;
        }
        Ok(json!({"id": format!("sig-{ts}"), "timestampMs": ts}))
    });
    let out = match res {
        Ok(v) => v.to_string(),
        Err(e) => json!({"error": e}).to_string(),
    };
    env.new_string(out).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_pc_android_bridges_signal_SignalNative_nativeSendAttachment(
    mut env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    recipient_id: JString,
    is_group: jboolean,
    data: JByteArray,
    mime_type: JString,
    caption: JString,
    is_voice: jboolean,
    _duration_sec: jint,
) -> jstring {
    let Some(session) = sessions().lock().ok().and_then(|m| m.get(&handle).cloned()) else {
        return std::ptr::null_mut();
    };
    let Ok(recip) = env.get_string(&recipient_id).map(|s| s.to_string_lossy().into_owned()) else {
        return std::ptr::null_mut();
    };
    let Ok(bytes) = env.convert_byte_array(&data) else {
        return std::ptr::null_mut();
    };
    let mime = env
        .get_string(&mime_type)
        .map(|s| s.to_string_lossy().into_owned())
        .unwrap_or_else(|_| "application/octet-stream".into());
    let cap = env
        .get_string(&caption)
        .map(|s| s.to_string_lossy().into_owned())
        .unwrap_or_default();
    let ts = now_ms();
    let res: Result<serde_json::Value, String> = block_on_local(move || async move {
        let mut guard = session.manager.lock().await;
        let mgr = guard.as_mut().ok_or_else(|| "Signal is not connected.".to_string())?;
        let spec = AttachmentSpec {
            content_type: mime,
            length: bytes.len(),
            file_name: None,
            preview: None,
            voice_note: if is_voice != 0 { Some(true) } else { None },
            borderless: None,
            width: None,
            height: None,
            caption: if cap.is_empty() { None } else { Some(cap.clone()) },
            blur_hash: None,
        };
        let pointer = mgr
            .upload_attachment(spec, bytes)
            .await
            .map_err(|_| "Could not upload attachment.".to_string())?
            .map_err(|_| "Could not upload attachment.".to_string())?;
        let dm = DataMessage {
            body: if cap.is_empty() { None } else { Some(cap) },
            attachments: vec![pointer],
            timestamp: Some(ts),
            ..Default::default()
        };
        if is_group != 0 || recip.starts_with("group:") {
            let key_hex = recip.strip_prefix("group:").unwrap_or(&recip);
            let master_key = hex::decode(key_hex).map_err(|_| "Invalid group ID.".to_string())?;
            mgr.send_message_to_group(&master_key, dm, ts)
                .await
                .map_err(|_| "Could not send Signal group attachment.".to_string())?;
        } else {
            let recipient = parse_recipient(&recip)?;
            mgr.send_message(recipient, dm, ts)
                .await
                .map_err(|_| "Could not send Signal attachment.".to_string())?;
        }
        Ok(json!({"id": format!("sig-{ts}"), "timestampMs": ts}))
    });
    let out = match res {
        Ok(v) => v.to_string(),
        Err(e) => json!({"error": e}).to_string(),
    };
    env.new_string(out).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_pc_android_bridges_signal_SignalNative_nativeMarkRead(
    mut env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    recipient_id: JString,
    timestamps_csv: JString,
) {
    let Some(session) = sessions().lock().ok().and_then(|m| m.get(&handle).cloned()) else {
        return;
    };
    let Ok(recip) = env.get_string(&recipient_id).map(|s| s.to_string_lossy().into_owned()) else {
        return;
    };
    let Ok(csv) = env.get_string(&timestamps_csv).map(|s| s.to_string_lossy().into_owned()) else {
        return;
    };
    let timestamps: Vec<u64> = csv
        .split(',')
        .filter_map(|s| s.trim().strip_prefix("sig-").unwrap_or(s.trim()).parse::<u64>().ok())
        .collect();
    if timestamps.is_empty() {
        return;
    }
    let Ok(recipient) = parse_recipient(&recip) else { return };
    let ts = now_ms();
    spawn_local_task(move || async move {
        let mut guard = session.manager.lock().await;
        if let Some(mgr) = guard.as_mut() {
            let rm = ReceiptMessage {
                r#type: Some(presage::libsignal_service::proto::receipt_message::Type::Read as i32),
                timestamp: timestamps,
            };
            let _ = mgr.send_message(recipient, rm, ts).await;
        }
    });
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_pc_android_bridges_signal_SignalNative_nativeClose(
    _env: JNIEnv,
    _cls: JClass,
    handle: jlong,
) {
    if let Ok(mut map) = sessions().lock() {
        if let Some(sess) = map.remove(&handle) {
            if let Ok(mut bg) = sess.bg_task.lock() {
                if let Some(t) = bg.take() {
                    t.abort();
                }
            }
        }
    }
}


fn normalize_e164(raw: &str) -> Option<String> {
    let trimmed = raw.trim();
    let mut digits = String::new();
    for c in trimmed.chars() {
        if c.is_ascii_digit() {
            digits.push(c);
        }
    }
    if digits.len() < 6 || digits.len() > 15 {
        return None;
    }
    Some(format!("+{digits}"))
}

fn service_chat_id(id: ServiceId) -> String {
    match id {
        ServiceId::Pni(pni) => format!("pni:{}", Uuid::from(pni)),
        ServiceId::Aci(aci) => Uuid::from(aci).to_string(),
    }
}

fn parse_recipient(recip: &str) -> Result<ServiceId, String> {
    if let Some(rest) = recip.strip_prefix("pni:") {
        let uuid = Uuid::parse_str(rest).map_err(|_| "Invalid Signal contact ID.".to_string())?;
        return Ok(ServiceId::Pni(uuid.into()));
    }
    let uuid = Uuid::parse_str(recip).map_err(|_| "Invalid Signal contact ID.".to_string())?;
    Ok(ServiceId::Aci(uuid.into()))
}

/// Look up a phone number with Signal contact discovery (CDSI).
/// Returns JSON: {"id":"<aci or pni:uuid>"} when the number is on Signal,
/// {"notFound":true} when it is not, or {"error":"..."} on failure.
/// The phone number is never logged.
#[unsafe(no_mangle)]
pub extern "system" fn Java_pc_android_bridges_signal_SignalNative_nativeLookupPhone(
    mut env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    phone_number: JString,
) -> jstring {
    let Some(session) = sessions().lock().ok().and_then(|m| m.get(&handle).cloned()) else {
        return std::ptr::null_mut();
    };
    let Ok(raw) = env.get_string(&phone_number).map(|s| s.to_string_lossy().into_owned()) else {
        return std::ptr::null_mut();
    };
    let Some(e164) = normalize_e164(&raw) else {
        let out = json!({"error": "Enter a phone number with country code."}).to_string();
        return env.new_string(out).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut());
    };
    let res: Result<serde_json::Value, String> = block_on_local(move || async move {
        let mut guard = session.manager.lock().await;
        let mgr = guard.as_mut().ok_or_else(|| "Signal is not connected.".to_string())?;
        let found = mgr
            .discover_contacts_by_phone_number([e164.as_str()])
            .await
            .map_err(|_| "Could not look up that number.".to_string())?;
        match found.into_iter().next().and_then(|(_, id)| id) {
            Some(id) => Ok(json!({"id": service_chat_id(id)})),
            None => Ok(json!({"notFound": true})),
        }
    });
    let out = match res {
        Ok(v) => v.to_string(),
        Err(e) => json!({"error": e}).to_string(),
    };
    env.new_string(out).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn sqlcipher_store_is_encrypted_at_rest_and_rejects_wrong_key() {
        let dir = std::env::temp_dir().join(format!("klsignal-test-{}", Uuid::from_u128(now_ms() as u128 ^ (std::process::id() as u128) << 64)));
        std::fs::create_dir_all(&dir).unwrap();
        let db_path = dir.join("signal.sqlcipher");
        let path_str = db_path.to_str().unwrap();

        let key1 = [0x4Au8; 32];
        let key2 = [0x99u8; 32];

        assert!(open_encrypted_store(path_str, &[1, 2, 3]).await.is_err());

        let store = open_encrypted_store(path_str, &key1).await.expect("open encrypted store");
        drop(store);

        let raw = std::fs::read(&db_path).expect("read encrypted db file");
        assert!(
            !raw.windows(15).any(|w| w == b"SQLite format 3"),
            "plaintext SQLite header must never appear on disk"
        );

        assert!(
            open_encrypted_store(path_str, &key2).await.is_err(),
            "wrong key must fail to open SQLCipher database"
        );

        let _reopened = open_encrypted_store(path_str, &key1)
            .await
            .expect("reopen with original key must succeed");

        let _ = std::fs::remove_dir_all(&dir);
    }
}
