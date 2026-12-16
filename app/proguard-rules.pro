# Keep kotlinx.serialization & Concentus classes cleanly
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.chadyi.c1pro.**$$serializer { *; }
-keepclassmembers class com.chadyi.c1pro.** {
    *** Companion;
}
-keep class io.github.jaredmdobson.concentus.** { *; }
-keep class org.java_websocket.** { *; }
-keep class com.k2fsa.sherpa.onnx.** { *; }
