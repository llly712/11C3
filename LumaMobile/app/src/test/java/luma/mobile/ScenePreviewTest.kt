package luma.mobile

import org.junit.Assert.*
import org.junit.Test

class ScenePreviewTest {
    private val defaults=ScenePreview(emptyMap())
    @Test fun defaultFramesAndBoundaries() {
        assertEquals(0,defaults.frame(1,0))
        assertEquals(0xff7828,defaults.frame(1,1000))
        assertEquals(0x7f3c14,defaults.frame(1,1500))
        assertEquals(0xff0000,defaults.frame(2,0))
        assertEquals(0x00ff00,defaults.frame(2,680))
        assertEquals(0x0000ff,defaults.frame(2,1360))
        assertEquals(0xff0000,defaults.frame(2,2048))
        assertEquals(0xff0000,defaults.frame(3,249))
        assertEquals(0x00ff00,defaults.frame(3,250))
        assertEquals(0xffff00,defaults.frame(3,999))
        assertEquals(0xffffff,defaults.frame(4,39))
        assertEquals(0,defaults.frame(4,40))
        assertTrue(defaults.frame(4,40,softenFlash=true)!=0)
    }
    @Test fun customEffectsAndSpeed() {
        val scene=ScenePreview(mapOf(
            0x1c to byteArrayOf(-56),
            0x3a to byteArrayOf(100,40,20,-24,3,25),
            0x3b to (byteArrayOf(-24,3,1,3,-1,0,0,0,-1,0,0,0,-1)+ByteArray(3)),
            0x3c to (byteArrayOf(100,0,2,0,11,22,33,44,55,66)+ByteArray(6)),
            0x3d to byteArrayOf(100,110,120,-56,0,20)
        ))
        assertEquals(0x190a05,scene.frame(1,0))
        assertEquals(0x642814,scene.frame(1,250))
        assertEquals(0x3f00bf,scene.frame(2,125))
        assertEquals(0x2c3742,scene.frame(3,50))
        assertEquals(0x0b1621,scene.frame(3,100))
        assertEquals(0x646e78,scene.frame(4,19))
        assertEquals(0,scene.frame(4,20))
    }
    @Test fun malformedDataFallsBackAndBothGainsApply() {
        val scene=ScenePreview(mapOf(0x36 to byteArrayOf(50),1 to byteArrayOf(75),
            0x3a to ByteArray(6),0x3b to ByteArray(1),0x3c to ByteArray(16),0x3d to ByteArray(0)))
        assertEquals(0x602d0f,scene.frame(1,1000))
        assertEquals(0x400000,scene.frame(2,0,50))
        assertEquals(0x600000,scene.frame(3,0))
        assertEquals(0x606060,scene.frame(4,0))
    }
}
