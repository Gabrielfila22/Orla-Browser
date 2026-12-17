# GeckoView inclui as regras JNI no AAR.
-keepattributes InnerClasses,EnclosingMethod,Signature
-keep class br.com.orla.browser.OrlaCore { native <methods>; }
-keep class org.mozilla.gecko.util.DebugConfig { *; }
