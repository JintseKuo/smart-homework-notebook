# Smart Homework Notebook ProGuard rules.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}

-keep,includedescriptorclasses class com.jintse.smarthomework.model.**$$serializer { *; }
-keepclassmembers class com.jintse.smarthomework.model.** {
    *** Companion;
}
-keepclasseswithmembers class com.jintse.smarthomework.model.** {
    kotlinx.serialization.KSerializer serializer(...);
}
