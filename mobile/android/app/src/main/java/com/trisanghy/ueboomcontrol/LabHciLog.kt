package com.trisanghy.ueboomcontrol

import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.util.Locale

/** Offline Android H4 BTSnoop reader. Only legacy EQ/Magic frames from the
 * explicitly selected Classic speaker are exported. No HCI keys, audio,
 * contacts, device addresses, or unrelated RFCOMM payloads are exported. */
internal object LabHciLog {
    private fun u(b:Byte)=b.toInt() and 255
    private fun le(b:ByteArray,i:Int)=u(b[i]) or (u(b[i+1]) shl 8)
    private fun hex(n:Int)=String.format(Locale.US,"%04X",n)
    private fun bytes(b:ByteArray)=b.joinToString(" "){String.format(Locale.US,"%02X",u(it))}
    private val codes=setOf(0x0177,0x0178,0x0179,0x0188,0x0189,0x018a,0x0207,0x0208,0x0209,0x0440,0x0441,0x0444,0x0445,0x0160,0x0161,0x0162,0x0163,0x0164,0x0165,0x016b,0x016c,0x0193,0x0194,0x0195,0x0196,0x0197,0x019b,0x019c,0x01b7,0x01b8,0x01b9,0x0413,0x0414,0x0415,0x0426,0x042a,0x042b)
    data class Result(val records:Int,val matchedConnections:Int,val rfcommFrames:Int,val lines:List<String>,val omitted:Int){
        fun report()=buildString{
            append("UE EQ/Magic HCI · Language/PartyUp · records=").append(records).append(" · kết nối đúng loa=").append(matchedConnections)
            append(" · RFCOMM UIH=").append(rfcommFrames).append(" · lệnh lọc=").append(lines.size+omitted)
            if(matchedConnections==0)append("\nKhông thấy lần kết nối Classic của loa đã chọn. Hãy bật HCI đầy đủ rồi ngắt/kết nối lại loa trước khi thử EQ.")
            else if(lines.isEmpty())append("\nChưa thấy lệnh điều khiển Legacy. Có thể log bị lọc, thiếu phiên mở RFCOMM hoặc giao thức khác.")
            lines.forEach{append('\n').append(it)}
            if(omitted>0)append("\nĐã giới hạn log: ").append(omitted).append(" dòng tiếp theo không xuất.")
        }
    }
    private data class Channel(val handle:Int,val incoming:Boolean,val cid:Int)
    private data class Pending(val handle:Int,val incoming:Boolean,val id:Int)
    private data class Fragment(val expected:Int,var data:ByteArray)
    private data class Stream(val channel:Channel,val dlci:Int)
    fun parse(source:InputStream,address:String):Result{
        val target=address.split(":").map{it.toIntOrNull(16) ?: -1}
        require(target.size==6 && target.all{it in 0..255}){"Địa chỉ loa không hợp lệ"}
        val input=DataInputStream(source)
        val magic=ByteArray(8);input.readFully(magic)
        if(!magic.contentEquals(byteArrayOf(98,116,115,110,111,111,112,0)) || input.readInt()!=1 || input.readInt()!=1002)
            throw IOException("Cần tệp btsnoop HCI H4 (Android), không phải log văn bản")
        val handles=mutableSetOf<Int>()
        val channels=mutableSetOf<Channel>()
        val requests=mutableMapOf<Pending,Int>()
        val fragments=mutableMapOf<Pair<Int,Boolean>,Fragment>()
        val streams=mutableMapOf<Stream,ByteArray>()
        val lines=mutableListOf<String>()
        var records=0;var connections=0;var rfcomm=0;var omitted=0;var total=16L
        var origin:Long?=null
        fun reset(h:Int){
            handles.remove(h);channels.removeAll{it.handle==h};requests.keys.removeAll{it.handle==h}
            fragments.keys.removeAll{it.first==h};streams.keys.removeAll{it.channel.handle==h}
        }
        fun legacy(channel:Channel,dlci:Int,payload:ByteArray,time:Long){
            val key=Stream(channel,dlci)
            val data=(streams[key] ?: byteArrayOf())+payload
            var pos=0
            while(pos<data.size){
                val length=u(data[pos])
                if(length<2){streams.remove(key);return}
                if(pos+length+1>data.size)break
                val f=data.copyOfRange(pos,pos+length+1);pos+=length+1
                val cmd=(u(f[1]) shl 8) or u(f[2])
                val ack=cmd==0 && f.size==6 && ((u(f[3]) shl 8) or u(f[4])) in codes
                // Only known short EQ/Magic/mask packets. No arbitrary playlist or device data.
                if((cmd in codes && f.size<=32) || ack){
                    if(lines.size<2000){
                        val direction=if(channel.incoming)"RX" else "TX"
                        val label=if(ack)"ACK "+hex((u(f[3]) shl 8) or u(f[4])) else hex(cmd)
                        lines.add(String.format(Locale.US,"+%.3fs %s %s · %s",(time-(origin ?: time))/1000000.0,direction,label,bytes(f)))
                    }else omitted++
                }
            }
            val rest=data.copyOfRange(pos,data.size)
            if(rest.isEmpty())streams.remove(key) else if(rest.size<=256)streams[key]=rest else streams.remove(key)
        }
        fun l2cap(h:Int,incoming:Boolean,data:ByteArray,time:Long){
            if(data.size<4 || le(data,0)!=data.size-4)return
            val cid=le(data,2)
            if(cid==1){
                var i=4
                while(i+4<=data.size){
                    val code=u(data[i]);val id=u(data[i+1]);val size=le(data,i+2);val p=i+4
                    if(p+size>data.size)return
                    if(code==2 && size==4 && le(data,p)==3){
                        requests[Pending(h,incoming,id)]=le(data,p+2)
                    }else if(code==3 && size>=8){
                        val key=Pending(h,!incoming,id)
                        val scid=requests[key]
                        val dcid=le(data,p);val sourceCid=le(data,p+2);val result=le(data,p+4)
                        if(scid!=null && scid==sourceCid){
                            if(result==0 && dcid>=64 && scid>=64){
                                channels.add(Channel(h,!incoming,dcid));channels.add(Channel(h,incoming,scid))
                            }
                            if(result!=1)requests.remove(key)
                        }
                    }else if(code==6 && size==4){
                        val destination=le(data,p);val sourceCid=le(data,p+2)
                        val a=Channel(h,incoming,destination);val b=Channel(h,!incoming,sourceCid)
                        channels.remove(a);channels.remove(b);streams.keys.removeAll{it.channel==a || it.channel==b}
                    }
                    i=p+size
                }
                return
            }
            val channel=Channel(h,incoming,cid)
            if(channel !in channels)return
            var i=4
            while(i+4<=data.size){
                val addressByte=u(data[i]);val control=u(data[i+1]);val dlci=addressByte shr 2
                if(addressByte and 1==0)return
                var p=i+3
                val first=u(data[i+2])
                var length=first shr 1
                if(first and 1==0){if(p>=data.size)return;length=length or (u(data[p++]) shl 7)}
                val uih=control and 0xef==0xef
                // RFCOMM UIH P/F carries a credit octet for nonzero DLCI.
                if(uih && dlci!=0 && control and 0x10!=0)p++
                if(p+length>=data.size)return
                if(uih && dlci!=0 && length>0){rfcomm++;legacy(channel,dlci,data.copyOfRange(p,p+length),time)}
                if(control and 0xef==0x43 || control and 0xef==0x63)streams.remove(Stream(channel,dlci))
                i=p+length+1
            }
        }
        while(true){
            val first=input.read()
            if(first<0)break
            val original=(first shl 24) or (input.readUnsignedByte() shl 16) or (input.readUnsignedByte() shl 8) or input.readUnsignedByte()
            val size=input.readInt();val flags=input.readInt();input.readInt();val time=input.readLong()
            if(size !in 1..65540 || original<size)throw IOException("BTSnoop: độ dài record không hợp lệ")
            total+=24L+size
            if(total>128L*1024*1024 || records>=1000000)throw IOException("Log vượt giới hạn 128 MB / 1 triệu gói")
            val b=ByteArray(size);input.readFully(b);records++
            if(origin==null)origin=time
            if(original!=size){fragments.clear();streams.clear();continue}
            val incoming=flags and 1!=0
            if(u(b[0])==4 && b.size>=3){
                when(u(b[1])){
                    3->if(incoming && b.size>=14 && u(b[3])==0){
                        val h=le(b,4) and 0xfff
                        reset(h)
                        if((0..5).all{u(b[6+it])==target[5-it]} && u(b[12])==1){handles.add(h);connections++}
                    }
                    5->if(incoming && b.size>=7 && u(b[3])==0)reset(le(b,4) and 0xfff)
                }
            }else if(u(b[0])==2 && b.size>=5){
                val hf=le(b,1);val h=hf and 0xfff
                if(h !in handles || le(b,3)!=b.size-5)continue
                val key=h to incoming;val payload=b.copyOfRange(5,b.size)
                if((hf shr 12) and 3==1){
                    val fragment=fragments[key] ?: continue
                    fragment.data+=payload
                    if(fragment.data.size>=fragment.expected){
                        fragments.remove(key)
                        if(fragment.data.size==fragment.expected)l2cap(h,incoming,fragment.data,time)
                    }
                }else{
                    fragments.remove(key)
                    if(payload.size<4)continue
                    val expected=4+le(payload,0)
                    if(payload.size==expected)l2cap(h,incoming,payload,time)
                    else if(payload.size<expected)fragments[key]=Fragment(expected,payload)
                }
            }
        }
        return Result(records,connections,rfcomm,lines.toList(),omitted)
    }
}
