package luma.mobile

private fun colorOffset(id:Int) = when(id) {
    1,4 -> 0
    2,3 -> 4
    else -> error("未知灯效")
}

internal fun presetColor(id:Int,data:ByteArray):Int {
    val i=colorOffset(id)
    if(id==2 && data.u(3)==0) return 0xff0000
    return data.u(i)*65536+data.u(i+1)*256+data.u(i+2)
}

internal fun recolorPreset(id:Int,source:ByteArray,rgb:Int):ByteArray {
    val offset=colorOffset(id)
    checkedValue(0x39+id,source)
    return source.copyOf().apply {
        // The built-in wheel needs explicit stops before the first can be edited.
        if(id==2 && u(3)==0) {
            this[3]=3
            byteArrayOf(0,-1,0,0,0,-1).copyInto(this,7)
        }
        for(i in 0..2) this[offset+i]=(rgb ushr (16-i*8)).toByte()
    }
}
