# Keep Room entities, DAOs, and generated database classes
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }
-keep class app.mnemora.data.** { *; }
-keep class app.mnemora.domain.** { *; }

# Keep SQLCipher native bridges
-keep class net.zetetic.** { *; }
-keep class net.sqlcipher.** { *; }
-dontwarn net.zetetic.**

# Keep bundled ML Kit OCR & image labeling reflection hooks
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.** { *; }
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**

# Keep AndroidX Biometric, WorkManager, and Security Crypto
-keep class androidx.biometric.** { *; }
-keep class androidx.work.** { *; }
-keep class androidx.security.crypto.** { *; }
-keep class * extends androidx.work.Worker { *; }
-keep class * extends androidx.work.CoroutineWorker { *; }
-keep class * extends androidx.work.ListenableWorker { *; }

# Keep Kotlin coroutines and metadata used by Room/Compose
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-dontwarn kotlinx.coroutines.**

# Keep exported Android components
-keep class app.mnemora.capture.** { *; }
-keep class app.mnemora.browser.** { *; }
-keep class app.mnemora.widget.** { *; }
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
