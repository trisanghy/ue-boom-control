package com.trisanghy.ueboomcontrol
import org.junit.Test
class UiLanguageTest {
    @Test fun appPermissionsShortcut(){
        check(UiLanguage.text("Quyền ứng dụng","en")=="App permissions")
        check(UiLanguage.text("Quyền ứng dụng","zh-Hans")=="应用权限")
        check(UiLanguage.text("Quyền ứng dụng","vi")=="Quyền ứng dụng")
    }
    @Test fun defaultAndOrdering(){
        check(UiLanguage.normalize(null)=="en");check(UiLanguage.normalize("invalid")=="en")
        check(UiLanguage.choices.map{it.first}==listOf("en","vi","fr","es","de","ja","zh-Hans"))
        check(UiLanguage.text("Cài đặt",null)=="Settings")
        check(UiLanguage.text("Cài đặt","fr")=="Paramètres")
        check(UiLanguage.text("Cài đặt","ja")=="設定")
        check(UiLanguage.text("Cài đặt","zh-Hans")=="设置")
        check(UiLanguage.text("Cài đặt","vi")=="Cài đặt")
        check(UiLanguage.text("✓  Bật","en")=="✓  On")
        check(UiLanguage.text("ĐIỀU KHIỂN LOA","en")=="SPEAKER CONTROLS")
        check(UiLanguage.text("Điện áp pin: 4.017 V · số đo cũ","en")=="Battery voltage: 4.017 V · old reading")
        check(UiLanguage.text("Dòng hiện tại: 99 mA","en")=="Current: 99 mA")
        check(UiLanguage.text("NTS UE BOOM 5001","en")=="NTS UE BOOM 5001")
        check(UiLanguage.text("Loa xác nhận: Bật","en")=="Speaker confirmed: On")
        check(UiLanguage.text("28 giờ 5 phút","en")=="28 h 5 min")
    }
}
