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

# WorkManager / Room (keep DB impl for release/R8)
-keep class androidx.work.impl.WorkDatabase { *; }
-keep class androidx.work.impl.WorkDatabase_Impl { *; }
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Database class *
-dontwarn androidx.room.paging.**
