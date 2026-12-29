# Called from jni.cpp by name.
-keep class com.aircast.app.airplay.AirPlayNative { native <methods>; }
-keep interface com.aircast.app.airplay.AirPlayNative$Listener { *; }
-keepclassmembers class * implements com.aircast.app.airplay.AirPlayNative$Listener { public *; }
