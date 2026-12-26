# Called from Rust by name.
-keep class com.nuviomax.tv.MainActivity { public <methods>; native <methods>; }
-keep class com.nuviomax.tv.PlayerActivity { native <methods>; }
-keep class com.nuviomax.tv.WallActivity { native <methods>; }
-keep class com.nuviomax.tv.SiteActivity { native <methods>; }
-keep class com.nuviomax.tv.MusicService { native <methods>; }
-keep class com.nuviomax.tv.Words { native <methods>; }
-keep class org.rustls.platformverifier.** { *; }
# Called from the second player by name.
-keep class is.xyz.mpv.** { *; }
