# R8 / ProGuard rules for Randooom

-keep class com.sixcy.randooom.peer.PeerMessage { *; }
-keep class com.sixcy.randooom.peer.PeerUser { *; }
-keep class com.sixcy.randooom.peer.ChatGroup { *; }
-keep class com.sixcy.randooom.nostr.NostrBackupFile { *; }

# Quartz / Nostr
-keep class com.vitorpamplona.quartz.** { *; }
-dontwarn com.vitorpamplona.quartz.**

# Lazysodium / JNA (used by quartz NIP-49)
-keep class com.goterl.lazysodium.** { *; }
-dontwarn com.goterl.lazysodium.**
-keep class com.sun.jna.** { *; }
-dontwarn com.sun.jna.**

# Credentials
-keep class androidx.credentials.** { *; }
-dontwarn androidx.credentials.**
