package luma.mobile

import java.io.DataInputStream
import java.net.*
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

internal object NetProtocol {
    fun validCode(code:String)=code.matches(Regex("[a-zA-Z0-9]{12,32}"))
    fun address(host:String):InetAddress {
        val bytes=host.split('.')
        require(bytes.size==4 && bytes.all { it.length in 1..3 && it.all { c->c in '0'..'9' } && it.toInt() in 0..255 })
        return InetAddress.getByAddress(bytes.map { it.toInt().toByte() }.toByteArray()).also {
            require(it.isSiteLocalAddress || it.isLinkLocalAddress)
        }
    }
    fun setup(mode:Int,ssid:String,password:String,code:String):List<String>{
        if(mode==0)return listOf("NETOFF")
        require(mode in 1..2 && ssid.isNotBlank() && ssid.toByteArray().size in 1..32 && '\u0000' !in ssid){"网络名称需为 1–32 字节"}
        require(password.toByteArray().size in 8..63 && '\u0000' !in password){"Wi-Fi 密码需为 8–63 字节"}
        require(validCode(code) && code!=password){"请设置独立的 12–32 位字母或数字连接码"}
        fun hex(s:String)=s.toByteArray().joinToString(""){ "%02X".format(it.toInt() and 255) }
        val config="$mode:${hex(ssid)}:${hex(password)}:$code"
        return listOf("NETBEGIN")+config.chunked(16).map{"NET+$it"}+"NETSAVE"
    }
}

internal class WifiLink(private val socket:Socket,code:String){
    private val input=DataInputStream(socket.getInputStream())
    private val output=socket.getOutputStream()
    private val nonce=ByteArray(16).also { input.readFully(it) }
    private val mac=Mac.getInstance("HmacSHA256").apply{init(SecretKeySpec(code.toByteArray(),"HmacSHA256"))}
    private fun sign(data:ByteArray)=mac.doFinal(nonce+data).copyOf(16)
    fun exchange(data:ByteArray=ByteArray(16)){
        require(data.size==16)
        output.write(data+sign(data))
        val ack=ByteArray(17).also{input.readFully(it)}
        val proof=ByteArray(16).also{input.readFully(it)}
        check(MessageDigest.isEqual(sign(ack),proof)){"发射板身份校验失败"}
        ack.copyInto(nonce,0,1,17)
        check(ack.u(0)==0){if(ack.u(0)==1)"请先暂停板载节目" else "发射板未接受灯帧"}
    }
}
