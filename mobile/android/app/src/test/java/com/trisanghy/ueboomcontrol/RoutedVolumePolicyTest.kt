package com.trisanghy.ueboomcontrol

import org.junit.Assert.*
import org.junit.Test

class RoutedVolumePolicyTest{
    @Test fun mappingPreservesEveryCommonAndroidStep(){
        for(max in listOf(7,15,25,30,31))for(index in 0..max)
            assertEquals(index,RoutedVolumePolicy.index(RoutedVolumePolicy.normalize(index,max),max))
    }
    @Test fun endpointsAndBounds(){
        assertEquals(0,RoutedVolumePolicy.index(0,15))
        assertEquals(15,RoutedVolumePolicy.index(31,15))
        assertEquals(31,RoutedVolumePolicy.normalize(100,15))
        assertEquals(0,RoutedVolumePolicy.normalize(-1,15))
    }
}
