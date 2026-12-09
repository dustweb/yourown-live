package io.github.dustweb.yourownlive
import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test
class ApkCleanupTest{
    @Test fun deletesOnlyDirectStaleUpdateFilesAndKeepsVerifiedCandidate(){
        val parent=Files.createTempDirectory("apk-cleanup").toFile()
        try{
            val cache=File(parent,"cache").apply{mkdirs()}
            val folder=File(cache,"updates").apply{mkdirs()}
            val outside=File(cache,"outside.apk").apply{writeText("outside")}
            val current=File(folder,"YourOwn-Live-Android-1.3.1.apk").apply{writeText("old")}
            val stale=File(folder,"pending-YourOwn-Live-Android-1.3.2.apk").apply{writeText("partial")}
            val future=File(folder,"YourOwn-Live-Android-1.3.2.apk").apply{writeText("verified fixture")}
            val other=File(folder,"notes.txt").apply{writeText("keep")}
            val nested=File(folder,"nested.apk").apply{mkdirs()}
            val child=File(nested,"child.apk").apply{writeText("keep")}
            val link=File(folder,"escape.apk")
            Files.createSymbolicLink(link.toPath(),outside.toPath())
            assertEquals(2,ApkUpdater.cleanupStale(cache,"1.3.1","1.3.2"))
            assertFalse(current.exists());assertFalse(stale.exists())
            assertTrue(future.exists());assertTrue(other.exists());assertTrue(child.exists());assertTrue(outside.exists())
            assertTrue(Files.isSymbolicLink(link.toPath()))
            assertEquals(1,ApkUpdater.cleanupStale(cache,"1.3.2","1.3.2"))
            assertFalse(future.exists())
        }finally{parent.deleteRecursively()}
    }
    @Test fun refusesSymlinkedUpdateDirectory(){
        val parent=Files.createTempDirectory("apk-escape").toFile()
        try{
            val cache=File(parent,"cache").apply{mkdirs()}
            val outside=File(parent,"outside").apply{mkdirs()}
            val apk=File(outside,"old.apk").apply{writeText("keep")}
            Files.createSymbolicLink(File(cache,"updates").toPath(),outside.toPath())
            assertEquals(0,ApkUpdater.cleanupStale(cache,"1.3.1"))
            assertTrue(apk.exists())
        }finally{parent.deleteRecursively()}
    }
}
