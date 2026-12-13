package com.trisanghy.ueboomcontrol

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONObject

/** Metadata only, never downloads or installs firmware. Explicit user action. */
internal object LabFirmwareCheck {
    private fun encode(value:String)=URLEncoder.encode(value,"UTF-8").replace("+","%20")
    fun endpoint(model:String,revision:String,color:Int,firmware:String,os:String,language:String):String {
        val type=when(model){"BOOM 3"->"Mendocino";"MEGABOOM 3"->"Humboldt";else->error("Model chưa hỗ trợ kiểm tra")}
        require(revision.matches(Regex("[0-9]+([.][0-9]+){0,2}"))){"Chưa có revision phần cứng hợp lệ"}
        require(firmware.matches(Regex("[0-9]+[.][0-9]+[.][0-9]+"))){"Chưa có firmware hợp lệ"}
        require(LabIdentity.lookup(color)?.model==model){"Mã màu không khớp model"}
        val path=listOf(type,revision,color.toString(),firmware,"ota_update","HowHigh","7.22.0.355","Android",os,language)
        return "https://mobileupdate.ultimateears.com/api/speakers/"+path.joinToString("/"){encode(it)}
    }
    fun describe(json:JSONObject,current:String):String {
        // Do not use optBoolean's false default: absent data is not 'latest'.
        val available=(json.opt("isUpdateAvailable") as? Boolean)
            ?: (json.opt("updateAvailable") as? Boolean)
            ?: error("Máy chủ không trả trạng thái cập nhật rõ ràng")
        val recommended=(json.opt("isUpdateRecommended") as? Boolean) ?: (json.opt("updateRecommended") as? Boolean)
        val version=json.optString("version").takeIf{it.matches(Regex("[0-9]+([.][0-9]+){1,3}"))}
            ?: json.optJSONArray("updateStepInfoList")?.optJSONObject(0)?.optString("firmwareVersion")?.takeIf{it.matches(Regex("[0-9]+([.][0-9]+){1,3}"))}
        return buildString{
            append("Firmware hiện tại: "+current)
            append(if(available)"\nHãng báo có cập nhật phù hợp" else "\nHãng báo không có bản cập nhật phù hợp với thông số đã gửi")
            if(version!=null)append("\nPhiên bản được trả về: "+version)
            if(recommended!=null)append("\nHãng khuyến nghị: "+if(recommended)"Có" else "Không")
            append("\nChỉ kiểm tra thông tin; chưa tải hoặc cài firmware.")
        }
    }
    fun check(model:String,revision:String,color:Int,firmware:String,os:String,language:String):String {
        val connection=URL(endpoint(model,revision,color,firmware,os,language)).openConnection() as HttpURLConnection
        connection.connectTimeout=10000;connection.readTimeout=10000
        connection.instanceFollowRedirects=false
        connection.setRequestProperty("Accept","application/json")
        try{
            require(connection.responseCode==200){"Máy chủ hãng trả HTTP "+connection.responseCode}
            val out=java.io.ByteArrayOutputStream()
            connection.inputStream.use{input->
                val buf=ByteArray(4096)
                while(true){val n=input.read(buf);if(n<0)break;require(out.size()+n<=262144){"Phản hồi quá lớn"};out.write(buf,0,n)}
            }
            return describe(JSONObject(out.toString("UTF-8")),firmware)
        }finally{connection.disconnect()}
    }
}
