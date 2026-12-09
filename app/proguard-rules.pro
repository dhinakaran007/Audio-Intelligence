# Add project specific ProGuard rules here.
# Keep Navigation 3 @Serializable route keys
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

# Keep Android service referenced from AndroidManifest.xml
-keep class com.audi.audio.AudioNotificationListenerService { *; }
