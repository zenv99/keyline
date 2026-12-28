# TDLib startup patch (Telegram bridge)

TDLib 1.8.73, commit 61f2c63ee8aa0020f00d1d937b3eefb47a466767 (Boost Software License 1.0).

## Why

In stock TDLib, the network type starts as Unknown. When ConnectionCreator subscribes to
StateManager, Unknown counts as "network available" (only NetType::None counts as offline).
One second later StateManager::on_network_soft also turns Unknown into Other.
Requests sent before setTdlibParameters, including setNetworkType(none) and addProxy, are
queued and applied during init. If the network callback runs before the queued offline
request, TDLib can open a direct connection to Telegram before the proxy is confirmed.
That can expose the phone's IP address even when Route through Tor is on.

## Patch

tdlib-1.8.73-start-offline.patch:

- StateManager::on_network_soft no longer turns Unknown into Other.
- ConnectionCreator's state callback treats Unknown as offline, like None.

TDLib then stays offline from startup until the app sets a network type.

## App side

TelegramConnector.startSession holds TDLib offline before setTdlibParameters, with or
without a proxy. With a proxy it releases the network only after TDLib confirms the proxy.
Without a proxy it releases the network after setTdlibParameters, because the patched
TDLib would otherwise stay offline.

## Host check (Dec 28, 2026, Linux tdjson build, connect() calls logged with LD_PRELOAD)

Script: /var/tmp/kl-tdlib-netcheck/pc244_probe.py

| Build | Mode | Direct connects to Telegram |
|---|---|---|
| stock | no hold, no proxy, 10 runs | 10 of 10 |
| patched | no hold, no proxy, 10 runs | 0 of 10 |
| stock | hold offline + proxy, 25 runs | 0 of 25 (race not reproduced on host) |
| patched | hold offline + proxy, 25 runs | 0 of 25 |
| patched | hold offline + proxy, then release | proxy only (127.0.0.1:19050) |
| patched | no proxy, then release | direct, as intended |

## Status

Android libraries were built from the patched source for local testing only.
The startup behavior has not been checked on an Android device or emulator.
Telegram stays disabled: it needs both -Pkeyline.telegramBridge=true and
-Pkeyline.telegramBridgeLocalTest=true, and no Telegram API ID/hash is configured.
