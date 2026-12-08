package io.github.dustweb.yourownlive
import org.junit.Test
import org.junit.Assert.*
class ApkUpdaterTest{
    @Test fun extractsExactFilename(){
        val sha="a".repeat(64)
        assertEquals(sha,ApkUpdater.expectedDigest(sha+"  test.apk\n","test.apk"))
    }
    @Test(expected=IllegalStateException::class) fun refusesOtherFile(){
        ApkUpdater.expectedDigest("a".repeat(64)+"  other.apk","test.apk")
    }
}
