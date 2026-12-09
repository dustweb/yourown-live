package io.github.dustweb.yourownlive
import org.junit.Assert.*
import org.junit.Test
class LayoutPolicyTest{
    @Test fun adaptiveColumnsAndModes(){
        assertEquals(2,LayoutPolicy.gridColumns(360))
        assertEquals(4,LayoutPolicy.gridColumns(900))
        assertTrue(LayoutPolicy.splitWatch(800,false));assertFalse(LayoutPolicy.splitWatch(800,true))
        assertFalse(LayoutPolicy.wideDevice(850,400,400))
        assertTrue(LayoutPolicy.wideDevice(800,600,600))
        assertTrue(ThemeMode.SYSTEM.dark(true));assertFalse(ThemeMode.SYSTEM.dark(false))
        assertTrue(ThemeMode.DARK.dark(false));assertFalse(ThemeMode.LIGHT.dark(true))
    }
}
