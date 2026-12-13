package com.trisanghy.ueboomcontrol

import android.content.Context
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

internal class BatteryHistory(context:Context):SQLiteOpenHelper(context.applicationContext,"battery-history.db",null,4){
    override fun onCreate(db:SQLiteDatabase){
        db.execSQL("CREATE TABLE samples (speaker TEXT NOT NULL, at INTEGER NOT NULL, percent INTEGER NOT NULL, mode INTEGER NOT NULL, volume INTEGER NOT NULL, voltage_mv INTEGER, current_raw INTEGER, plugged INTEGER, PRIMARY KEY(speaker,at))")
    }
    override fun onUpgrade(db:SQLiteDatabase,oldVersion:Int,newVersion:Int){
        if(oldVersion<3){db.execSQL("ALTER TABLE samples ADD COLUMN voltage_mv INTEGER");db.execSQL("ALTER TABLE samples ADD COLUMN current_raw INTEGER")}
        if(oldVersion<4)db.execSQL("ALTER TABLE samples ADD COLUMN plugged INTEGER")
    }
    fun add(address:String,sample:BatterySample){
        val db=writableDatabase
        val previous=db.rawQuery("SELECT at,percent,mode,volume,voltage_mv,current_raw,plugged FROM samples WHERE speaker=? ORDER BY at DESC LIMIT 1",arrayOf(address)).use{c->if(c.moveToFirst())BatterySample(c.getLong(0),c.getInt(1),c.getInt(2),c.getInt(3),if(c.isNull(4))null else c.getInt(4),if(c.isNull(5))null else c.getInt(5),if(c.isNull(6))null else c.getInt(6)==1) else null}
        if(previous!=null && sample.at>previous.at && sample.at-previous.at<180000L && sample.percent==previous.percent && sample.mode==previous.mode && sample.volume==previous.volume && sample.voltageMv==previous.voltageMv && sample.currentRaw==previous.currentRaw && sample.plugged==previous.plugged && sample.voltageMv==null)return
        val row=ContentValues().apply{put("speaker",address);put("at",sample.at);put("percent",sample.percent);put("mode",sample.mode);put("volume",sample.volume);sample.voltageMv?.let{put("voltage_mv",it)};sample.currentRaw?.let{put("current_raw",it)};sample.plugged?.let{put("plugged",if(it)1 else 0)}}
        db.insertWithOnConflict("samples",null,row,SQLiteDatabase.CONFLICT_REPLACE)
        db.delete("samples","at<?",arrayOf((sample.at-90L*24*3600000).toString()))
        db.execSQL("DELETE FROM samples WHERE speaker=? AND at < (SELECT at FROM samples WHERE speaker=? ORDER BY at DESC LIMIT 1 OFFSET 29999)",arrayOf(address,address))
    }
    fun read(address:String,now:Long,from:Long=0L):List<BatterySample>{
        val list=mutableListOf<BatterySample>()
        readableDatabase.rawQuery("SELECT at,percent,mode,volume,voltage_mv,current_raw,plugged FROM samples WHERE speaker=? AND at>=? AND at<=? ORDER BY at",arrayOf(address,from.toString(),now.toString())).use{c->while(c.moveToNext())list.add(BatterySample(c.getLong(0),c.getInt(1),c.getInt(2),c.getInt(3),if(c.isNull(4))null else c.getInt(4),if(c.isNull(5))null else c.getInt(5),if(c.isNull(6))null else c.getInt(6)==1))}
        return list
    }
}
