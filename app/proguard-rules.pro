# Add project specific ProGuard rules here.
# Preserves MediaPipe Tasks Vision JNI/protobuf classes, CameraX pipelines,
# AccessibilityService, and ForegroundService entrypoints under R8 minification.

-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# MediaPipe Tasks Vision & JNI bridges
-keep class com.google.mediapipe.** { *; }
-keep interface com.google.mediapipe.** { *; }
-dontwarn com.google.mediapipe.**

# Protobuf & Lite runtime used by MediaPipe Task bundles
-keep class com.google.protobuf.** { *; }
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite {
    <fields>;
}
-dontwarn com.google.protobuf.**

# AutoValue & Guava optional annotations referenced by MediaPipe
-dontwarn com.google.auto.value.**
-dontwarn com.google.common.**
-dontwarn javax.annotation.**

# Android AccessibilityService & ForegroundService components
-keep public class com.example.service.GestureAccessibilityService { *; }
-keep public class com.example.service.VisionControlForegroundService { *; }

# CameraX core & Camera2 interop
-keep class androidx.camera.** { *; }
-dontwarn androidx.camera.**
