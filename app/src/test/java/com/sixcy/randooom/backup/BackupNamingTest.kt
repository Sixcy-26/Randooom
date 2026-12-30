package com.sixcy.randooom.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupNamingTest {

    @Test
    fun uidHash16_isStableAnd16HexChars() {
        val h1 = BackupSnapshotBuilder.uidHash16("firebase-uid-123")
        val h2 = BackupSnapshotBuilder.uidHash16("firebase-uid-123")
        assertEquals(h1, h2)
        assertEquals(16, h1.length)
        assertTrue(h1.matches(Regex("^[0-9a-f]{16}$")))
    }

    @Test
    fun uidHash16_differsPerFirebaseUid() {
        val a = BackupSnapshotBuilder.uidHash16("uid-a")
        val b = BackupSnapshotBuilder.uidHash16("uid-b")
        assertNotEquals(a, b)
    }

    @Test
    fun accountFileNameForUid_usesRandooom2PrefixAndJson() {
        val name = BackupSnapshotBuilder.accountFileNameForUid("uid-abc")
        assertTrue(name.startsWith("randooom2_backup_"))
        assertTrue(name.endsWith(".json"))
        assertTrue(name.contains(BackupSnapshotBuilder.uidHash16("uid-abc")))
    }

    @Test
    fun workName_namespacedPerUidHash() {
        val w1 = BackupSnapshotBuilder.workName("uid:first")
        val w2 = BackupSnapshotBuilder.workName("uid:second")
        assertTrue(w1.startsWith("com.sixcy.randooom2.drive_backup."))
        assertNotEquals(w1, w2)
    }
}
