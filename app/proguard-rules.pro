# Riduzione del codice (R8) senza rinominare nulla: toglie solo ciò che non viene mai usato
-dontobfuscate
# TensorFlow Lite: classi chiamate dal codice nativo
-keep class org.tensorflow.lite.** { *; }
-dontwarn org.tensorflow.lite.**
# elenco completo dei metadati: i nomi dei tag EXIF si leggono per riflessione
-keepclassmembers class androidx.exifinterface.media.ExifInterface { public static final java.lang.String TAG_*; }
# lavori in background creati per nome da WorkManager
-keep class * extends androidx.work.ListenableWorker { <init>(...); }
-keep class eu.iz2oii.cercafoto.UnitaCollegata { *; }
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**
