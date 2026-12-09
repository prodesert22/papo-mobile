package chat.papo.mobile

import chat.papo.mobile.platform.IosDatabaseFactory
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Os bancos ficam fora dos backups do iCloud e do iTunes, como no Android (`allowBackup=false`). */
@OptIn(ExperimentalForeignApi::class)
class BackupExclusionTest {
    private val directory = "${NSTemporaryDirectory()}papo-backup-${NSUUID().UUIDString}"

    @AfterTest
    fun cleanUp() {
        NSFileManager.defaultManager.removeItemAtPath(directory, error = null)
    }

    @Test
    fun databaseDirectoryIsExcludedFromBackups() {
        IosDatabaseFactory(directory)
        assertTrue(IosDatabaseFactory.isExcludedFromBackup(directory))
    }

    @Test
    fun excludingTwiceKeepsItExcluded() {
        IosDatabaseFactory(directory)
        IosDatabaseFactory(directory)
        assertTrue(IosDatabaseFactory.isExcludedFromBackup(directory))
    }

    @Test
    fun aFolderNobodyMarkedIsStillBackedUp() {
        NSFileManager.defaultManager.createDirectoryAtPath(directory, withIntermediateDirectories = true, attributes = null, error = null)
        assertFalse(IosDatabaseFactory.isExcludedFromBackup(directory))
    }

    @Test
    fun aMissingPathCannotBeMarked() {
        assertFalse(IosDatabaseFactory.excludeFromBackup("$directory/nao-existe"))
    }
}
