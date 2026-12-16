# Private calling pcTest build (R8 on). Broad keeps: the app is driven by JNI from the Haskell core, kotlinx.serialization,
# a WebView JS bridge and reflection in some libraries, so only third-party code that we know is safe gets shrunk.
-keep class chat.simplex.** { *; }
-keep class pc.** { *; }
-keep class org.torproject.jni.** { *; }
-keep class net.freehaven.tor.control.** { *; }
-keep class fr.acinq.secp256k1.** { *; }
-keepclasseswithmembernames,includedescriptorclasses class * { native <methods>; }
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod, Exceptions
-keepclassmembers class * { @android.webkit.JavascriptInterface <methods>; }
# kotlinx.serialization (generated serializers outside chat.simplex.**)
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class ** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class **$$serializer { *; }
# Bouncy Castle: we use only the lightweight API directly; keep providers/reflective bits used by JCA lookups
-keep class org.bouncycastle.jcajce.provider.** { *; }
-keep class org.bouncycastle.jce.provider.** { *; }
-dontwarn **
-ignorewarnings

# Built-in JMP (Phone Link): Smack loads its startup classes and providers by name from XML; jxmpp/minidns are used through it.
-keep class org.jivesoftware.smack.** { *; }
-keep class org.jxmpp.** { *; }
-keep class org.minidns.** { *; }
