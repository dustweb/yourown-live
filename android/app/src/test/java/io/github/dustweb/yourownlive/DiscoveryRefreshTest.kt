package io.github.dustweb.yourownlive
import org.junit.Assert.*
import org.junit.Test
class DiscoveryRefreshTest{
    data class Card(val platform:Platform,val id:String)
    @Test fun onlySameConditionsRetainFailedPlatform(){
        val old=listOf(Card(Platform.BILIBILI,"a"),Card(Platform.HUYA,"b"),Card(Platform.DOUYU,"c"))
        val fresh=listOf(Card(Platform.BILIBILI,"new"))
        assertEquals(listOf(fresh[0],old[1]),DiscoveryRefresh.merge(old,fresh,setOf(Platform.HUYA),{it.platform},{it.id}))
        assertFalse(DiscoveryRefresh.sameQuery("a","b",listOf(Platform.HUYA),listOf(Platform.HUYA)))
        assertFalse(DiscoveryRefresh.sameQuery("a","a",listOf(Platform.HUYA),listOf(Platform.DOUYU)))
        assertTrue(DiscoveryRefresh.sameQuery("a","a",listOf(Platform.HUYA),listOf(Platform.HUYA)))
    }
}
