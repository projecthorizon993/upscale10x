# Keep TFLite and reflectively-loaded QNN classes
-keep class org.tensorflow.lite.** { *; }
-keep class com.qualcomm.qti.** { *; }
-dontwarn org.tensorflow.lite.**
-dontwarn com.qualcomm.qti.**
