# Keep kotlinx.serialization sidecar models
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.aim.recorder.storage.**$$serializer { *; }
-keepclassmembers class com.aim.recorder.storage.** {
    *** Companion;
}
-keepclasseswithmembers class com.aim.recorder.storage.** {
    kotlinx.serialization.KSerializer serializer(...);
}
