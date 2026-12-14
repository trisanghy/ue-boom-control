package com.trisanghy.ueboomcontrol

/** Official connect-screen model list, from user screenshots 2026-12-14.
 * Original drawable resources in installed official UE BOOM APK; vector fallback only; the catalog is not a protocol allow-list. */
internal object LabSpeakerCatalog {
    data class Model(val name:String,val art:Int,val note:String,val original:String)
    const val officialPackage="com.logitech.ueboom"
    fun original(context:android.content.Context,model:Model):android.graphics.drawable.Drawable?=runCatching{
        val r=context.packageManager.getResourcesForApplication(officialPackage)
        val id=r.getIdentifier(model.original,"drawable",officialPackage)
        if(id==0)null else r.getDrawable(id,null)
    }.getOrNull()
    val models=listOf(
        Model("EPICBOOM",R.drawable.lab_model_epicboom,"CPP · chưa kiểm chứng điều khiển","puccini_image_help"),
        Model("EVERBOOM",R.drawable.lab_model_everboom,"CPP · chưa kiểm chứng điều khiển","chopin_image_help"),
        Model("HYPERBOOM",R.drawable.lab_model_hyperboom,"CPP · chưa kiểm chứng điều khiển","mc_speaker_image_small"),
        Model("BOOM 4",R.drawable.lab_model_boom4,"CPP · chưa kiểm chứng điều khiển","men_plus_image_help"),
        Model("MEGABOOM 4",R.drawable.lab_model_megaboom4,"CPP · chưa kiểm chứng điều khiển","hum_plus_image_help"),
        Model("BOOM 3",R.drawable.lab_model_boom3,"Legacy · EQ, ngôn ngữ, Magic đã có HCI 1.4.38","boom_3"),
        Model("MEGABOOM 3",R.drawable.lab_model_megaboom3,"Legacy · EQ theo firmware 1.6.45","mega_boom_3"),
        Model("BOOM / BOOM 2",R.drawable.lab_model_boom2,"Legacy · BOOM 2 đã có mã theo firmware","boom_boom_2"),
        Model("MEGABOOM",R.drawable.lab_model_megaboom,"Legacy · kiểm tra theo model/firmware","mega_boom"),
        Model("ROLL / ROLL 2",R.drawable.lab_model_roll,"Chưa có giao thức kiểm chứng","roll"),
        Model("BLAST",R.drawable.lab_model_blast,"Chưa có giao thức kiểm chứng","blast"),
        Model("MEGABLAST",R.drawable.lab_model_megablast,"Chưa có giao thức kiểm chứng","mega_blast")
    )
}
