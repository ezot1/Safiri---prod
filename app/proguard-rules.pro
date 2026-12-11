# ProGuard Rules for Safiri Production Release

# Preserve Line Numbers for Crash Reporting / Play Console De-obfuscation
-keepattributes SourceFile,LineNumberTable,*Annotation*,Signature,InnerClasses,EnclosingMethod
-renamesourcefileattribute SourceFile

# Kotlin Coroutines & Reflection
-keepnames class kotlinx.coroutines.** { *; }
-keepclassmembers class kotlinx.coroutines.** { *; }

# Room Database
-keepclassmembers class * extends androidx.room.RoomDatabase { *; }
-dontwarn androidx.room.paging.**
-keep class * extends androidx.room.RoomDatabase

# Firebase (Auth, Firestore, App Check, AI Logic, Messaging, Functions)
-dontwarn com.google.firebase.**
-keep class com.google.firebase.** { *; }

# Models & Data Classes (Prevent field obfuscation for Firestore serialization)
-keep class com.example.models.** { *; }
-keep class com.example.database.** { *; }
-keepclassmembers class com.example.models.** {
    <fields>;
    <init>(...);
}
-keepclassmembers class com.example.database.** {
    <fields>;
    <init>(...);
}

# Google Play Services & Credential Manager
-keep class com.google.android.gms.** { *; }
-dontwarn com.google.android.gms.**
-keep class androidx.credentials.** { *; }
-keepclassmembers class androidx.credentials.** { *; }
-keep interface androidx.credentials.** { *; }
-keep class com.google.android.libraries.identity.googleid.** { *; }
-keepclassmembers class com.google.android.libraries.identity.googleid.** { *; }
-dontwarn androidx.credentials.**
