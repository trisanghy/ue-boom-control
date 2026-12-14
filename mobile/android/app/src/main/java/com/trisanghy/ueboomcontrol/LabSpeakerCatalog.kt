package com.trisanghy.ueboomcontrol

/** Official connect-screen model list, from user screenshots 2026-12-14.
 * Cropped user-supplied official app thumbnails; the catalog is not a protocol allow-list. */
internal object LabSpeakerCatalog {
    data class Model(val name:String,val art:Int,val note:String)
    val models=listOf(
        Model("EPICBOOM",R.drawable.lab_photo_epicboom,"CPP · chưa kiểm chứng điều khiển"),
        Model("EVERBOOM",R.drawable.lab_photo_everboom,"CPP · chưa kiểm chứng điều khiển"),
        Model("HYPERBOOM",R.drawable.lab_photo_hyperboom,"CPP · chưa kiểm chứng điều khiển"),
        Model("BOOM 4",R.drawable.lab_photo_boom4,"CPP · chưa kiểm chứng điều khiển"),
        Model("MEGABOOM 4",R.drawable.lab_photo_megaboom4,"CPP · chưa kiểm chứng điều khiển"),
        Model("BOOM 3",R.drawable.lab_photo_boom3,"Legacy · EQ, ngôn ngữ, Magic đã có HCI 1.4.38"),
        Model("MEGABOOM 3",R.drawable.lab_photo_megaboom3,"Legacy · EQ theo firmware 1.6.45"),
        Model("BOOM / BOOM 2",R.drawable.lab_photo_boom2,"Legacy · BOOM 2 đã có mã theo firmware"),
        Model("MEGABOOM",R.drawable.lab_photo_megaboom,"Legacy · kiểm tra theo model/firmware"),
        Model("ROLL / ROLL 2",R.drawable.lab_photo_roll,"Chưa có giao thức kiểm chứng"),
        Model("BLAST",R.drawable.lab_photo_blast,"Chưa có giao thức kiểm chứng"),
        Model("MEGABLAST",R.drawable.lab_photo_megablast,"Chưa có giao thức kiểm chứng")
    )
}
