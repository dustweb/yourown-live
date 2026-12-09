package io.github.dustweb.yourownlive

/** Retain stale cards only for failed platforms during an identical query.
 * A successful empty response must replace the previous platform's cards. */
internal object DiscoveryRefresh{
    fun sameQuery(oldQuery:String,newQuery:String,oldPlatforms:List<Platform>,newPlatforms:List<Platform>)=
        oldQuery==newQuery&&oldPlatforms==newPlatforms
    fun <T> merge(old:List<T>,fresh:List<T>,failed:Set<Platform>,platform:(T)->Platform,key:(T)->String,limit:Int=200):List<T>{
        val retained=old.filter{platform(it) in failed}
        return (fresh+retained).distinctBy(key).take(limit)
    }
}
