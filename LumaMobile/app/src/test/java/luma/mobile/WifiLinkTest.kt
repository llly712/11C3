package luma.mobile

import org.junit.Assert.*
import org.junit.Test
import java.io.DataInputStream
import java.net.*
import java.util.concurrent.FutureTask
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

class WifiLinkTest {
    private val key="DemoConnection123"
    @Test fun fragments(){
        val lines=NetProtocol.setup(2,"天依;WiFi","ab;12345 ",key)
        assertTrue(lines.all{it.toByteArray().size<=20})
        assertEquals("2:E5A4A9E4BE9D3B57694669:61623B313233343520:$key",lines.drop(1).dropLast(1).joinToString(""){it.drop(4)})
        assertEquals(listOf("NETOFF"),NetProtocol.setup(0,"","",""))
    }
    @Test fun invalidInputs(){
        for(ip in listOf("0.0.0.0","8.8.8.8","example.com","192.168.3.256"))
            assertTrue(runCatching{NetProtocol.address(ip)}.isFailure)
        assertEquals("192.168.4.1",NetProtocol.address("192.168.4.1").hostAddress)
        assertTrue(runCatching{NetProtocol.setup(1,"长".repeat(11),"12345678",key)}.isFailure)
        assertTrue(runCatching{NetProtocol.setup(1,"demo",key,key)}.isFailure)
    }
    @Test fun statusThenColour(){
        ServerSocket(0,1,InetAddress.getLoopbackAddress()).use{server->
            val frame=TxTarget(1,36).packet(0x66ccff,1,60)
            val task=FutureTask<Unit>{
                server.accept().use{con->
                    con.soTimeout=3000
                    val input=DataInputStream(con.getInputStream())
                    val output=con.getOutputStream()
                    val mac=Mac.getInstance("HmacSHA256").apply{init(SecretKeySpec(key.toByteArray(),"HmacSHA256"))}
                    var nonce=ByteArray(16){it.toByte()}
                    output.write(nonce)
                    for(payload in listOf(ByteArray(16),frame)){
                        val request=ByteArray(32).also{input.readFully(it)}
                        assertArrayEquals(payload+mac.doFinal(nonce+payload).copyOf(16),request)
                        val next=nonce.map{(it+1).toByte()}.toByteArray()
                        val ack=byteArrayOf(0)+next
                        output.write(ack)
                        output.write(mac.doFinal(nonce+ack).copyOf(16))
                        nonce=next
                    }
                }
            }
            Thread(task).start()
            Socket(server.inetAddress,server.localPort).use{socket->
                socket.soTimeout=3000
                val link=WifiLink(socket,key)
                link.exchange()
                link.exchange(frame)
            }
            task.get()
        }
    }
}
