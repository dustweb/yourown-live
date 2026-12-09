package io.github.dustweb.yourownlive
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
class CoverDiskCacheTest{
    @Test fun boundedAndExpired(){
        val folder=Files.createTempDirectory("cover-cache-test").toFile()
        var now=1000L
        try{
            val cache=CoverDiskCache(folder,40L,100L){now}
            val a=ByteArray(16){1};val b=ByteArray(16){2}
            cache.write("https://i0.hdslb.com/a?token=x",a)
            now+=10
            assertArrayEquals(a,cache.read("https://i0.hdslb.com/a?token=x"))
            now+=10;cache.write("https://i0.hdslb.com/b",b)
            assertNull(cache.read("https://i0.hdslb.com/a?token=x"))
            assertArrayEquals(b,cache.read("https://i0.hdslb.com/b"))
            assertTrue(folder.listFiles()!!.all{it.name.matches(Regex("[a-f0-9]{64}\\.cover"))})
            now+=101
            assertNull(cache.read("https://i0.hdslb.com/b"))
        }finally{folder.deleteRecursively()}
    }
    @Test fun restartAndReplacementRespectCapacity(){
        val folder=Files.createTempDirectory("cover-reopen").toFile()
        var now=1000L
        try{
            val a=ByteArray(16){1}
            val first=CoverDiskCache(folder,48L,10000L){now}
            first.write("a",a);now+=10;first.write("b",a)
            val second=CoverDiskCache(folder,48L,10000L){now}
            now+=10;second.write("c",a)
            assertNull(second.read("a"))
            assertTrue(folder.listFiles()!!.sumOf{it.length()}<=48L)
            now+=10;second.write("c",ByteArray(8))
            assertArrayEquals(a,second.read("b"))
            now+=10;first.write("d",a)
            assertTrue(folder.listFiles()!!.sumOf{it.length()}<=48L)
        }finally{folder.deleteRecursively()}
    }
    @Test fun fileCountIsBoundedAcrossRestart(){
        val folder=Files.createTempDirectory("cover-count").toFile()
        var now=1000L
        try{
            val first=CoverDiskCache(folder,100000L,100000L){now}
            repeat(256){now++;first.write("room-$it",byteArrayOf(1))}
            val second=CoverDiskCache(folder,100000L,100000L){now}
            now++;second.write("new",byteArrayOf(2))
            assertEquals(256,folder.listFiles()!!.size)
            assertNull(second.read("room-0"))
            assertArrayEquals(byteArrayOf(2),second.read("new"))
        }finally{folder.deleteRecursively()}
    }
    @Test fun redirectsMustStayHttpsAndAllowlisted(){
        assertEquals("https://i1.hdslb.com/a.jpg",CoverLoader.safeRedirect("https://i0.hdslb.com/a.jpg","https://i1.hdslb.com/a.jpg"))
        assertNull(CoverLoader.safeRedirect("https://i0.hdslb.com/a.jpg","http://i1.hdslb.com/a.jpg"))
        assertNull(CoverLoader.safeRedirect("https://i0.hdslb.com/a.jpg","https://hdslb.com.attacker.invalid/a.jpg"))
    }
}
