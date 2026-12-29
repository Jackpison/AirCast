# Called from jni.cpp by name.
-keep class com.aircast.core.AirPlayNative { native <methods>; }
-keep interface com.aircast.core.AirPlayNative$Listener { *; }
-keepclassmembers class * implements com.aircast.core.AirPlayNative$Listener { public *; }
