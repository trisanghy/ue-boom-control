package com.trisanghy.ueboomcontrol
import org.junit.Test
class LabQuickAccessTest {
    @Test fun normalizeSafeSpotifyLinks(){
        val id="0123456789ABCDEFGHIJKL"
        check(LabQuickAccess.normalize("https://open.spotify.com/playlist/"+id+"?si=abc")=="spotify:playlist:"+id)
        check(LabQuickAccess.normalize("spotify:album:"+id)=="spotify:album:"+id)
        check(LabQuickAccess.normalize("https://open.spotify.com.evil/playlist/"+id)==null)
        check(LabQuickAccess.normalize("intent://spotify/"+id)==null)
        check(LabQuickAccess.normalize("spotify:playlist:short")==null)
        check(LabQuickAccess.normalize("https://open.spotify.com/playlist/"+id+"/extra")==null)
    }
    @Test fun wakeRequiresStatus(){
        check(LabQuickAccess.isWake(3,0,true))
        check(!LabQuickAccess.isWake(3,0,false))
        check(!LabQuickAccess.isWake(3,0,null))
        check(!LabQuickAccess.isWake(3,1,true))
        check(!LabQuickAccess.isWake(1,0,true))
    }
}
