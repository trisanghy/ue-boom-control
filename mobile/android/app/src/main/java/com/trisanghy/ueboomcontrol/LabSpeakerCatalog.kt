package com.trisanghy.ueboomcontrol

/** Official connect-screen model list, from user screenshots 2026-12-14.
 * Native illustrative silhouettes; the catalog is not a protocol allow-list. */
internal object LabSpeakerCatalog {
    data class Model(val name:String,val art:Int,val note:String)
    val models=listOf(
        Model("EPICBOOM",R.drawable.lab_model_epicboom,"CPP · chưa kiểm chứng điều khiển"),
        Model("EVERBOOM",R.drawable.lab_model_everboom,"CPP · chưa kiểm chứng điều khiển"),
        Model("HYPERBOOM",R.drawable.lab_model_hyperboom,"CPP · chưa kiểm chứng điều khiển"),
        Model("BOOM 4",R.drawable.lab_model_boom4,"CPP · chưa kiểm chứng điều khiển"),
        Model("MEGABOOM 4",R.drawable.lab_model_megaboom4,"CPP · chưa kiểm chứng điều khiển"),
        Model("BOOM 3",R.drawable.lab_model_boom3,"Legacy · EQ, ngôn ngữ, Magic đã có HCI 1.4.38"),
        Model("MEGABOOM 3",R.drawable.lab_model_megaboom3,"Legacy · EQ theo firmware 1.6.45"),
        Model("BOOM / BOOM 2",R.drawable.lab_model_boom2,"Legacy · BOOM 2 đã có mã theo firmware"),
        Model("MEGABOOM",R.drawable.lab_model_megaboom,"Legacy · kiểm tra theo model/firmware"),
        Model("ROLL / ROLL 2",R.drawable.lab_model_roll,"Chưa có giao thức kiểm chứng"),
        Model("BLAST",R.drawable.lab_model_blast,"Chưa có giao thức kiểm chứng"),
        Model("MEGABLAST",R.drawable.lab_model_megablast,"Chưa có giao thức kiểm chứng")
    )
}
