package com.trisanghy.ueboomcontrol

import android.content.Context
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

internal class BatteryHistory(context:Context):SQLiteOpenHelper(context.applicationContext,"battery-history.db",null,2){
    override fun onCreate(db:SQLiteDatabase){
        db.execSQL("CREATE TABLE samples (speaker TEXT NOT NULL, at INTEGER NOT NULL, percent INTEGER NOT NULL, mode INTEGER NOT NULL, volume INTEGER NOT NULL, PRIMARY KEY(speaker,at))")
        createVolumeTable(db)
    }
    private fun createVolumeTable(db:SQLiteDatabase){
        db.execSQL("CREATE TABLE IF NOT EXISTS volume_samples (speaker TEXT NOT NULL, at INTEGER NOT NULL, level INTEGER NOT NULL, PRIMARY KEY(speaker,at))")
    }
    override fun onUpgrade(db:SQLiteDatabase,oldVersion:Int,newVersion:Int){if(oldVersion<2)createVolumeTable(db)}
    fun addVolume(address:String,sample:VolumeSample){
        val db=writableDatabase
        val row=ContentValues().apply{put("speaker",address);put("at",sample.at);put("level",sample.level)}
        db.insertWithOnConflict("volume_samples",null,row,SQLiteDatabase.CONFLICT_REPLACE)
        db.delete("volume_samples","at<?",arrayOf((sample.at-90L*24*3600000).toString()))
        db.execSQL("DELETE FROM volume_samples WHERE speaker=? AND at < (SELECT at FROM volume_samples WHERE speaker=? ORDER BY at DESC LIMIT 29999)",arrayOf(address,address))
    }
    fun readVolume(address:String,now:Long):List<VolumeSample>{
        val result=mutableListOf<VolumeSample>()
        readableDatabase.rawQuery("SELECT at,level FROM volume_samples WHERE speaker=? AND at<=? ORDER BY at",arrayOf(address,now.toString())).use{c->while(c.moveToNext())result.add(VolumeSample(c.getLong(0),c.getInt(1)))}
        return result
    }
    fun add(address:String,sample:BatterySample){
        val db=writableDatabase
        val previous=db.rawQuery("SELECT at,percent,mode,volume FROM samples WHERE speaker=? ORDER BY at DESC LIMIT 1",arrayOf(address)).use{c->if(c.moveToFirst())BatterySample(c.getLong(0),c.getInt(1),c.getInt(2),c.getInt(3)) else null}
        if(previous!=null && sample.at>previous.at && sample.at-previous.at<180000L && sample.percent==previous.percent && sample.mode==previous.mode && sample.volume==previous.volume)return
        val row=ContentValues().apply{put("speaker",address);put("at",sample.at);put("percent",sample.percent);put("mode",sample.mode);put("volume",sample.volume)}
        db.insertWithOnConflict("samples",null,row,SQLiteDatabase.CONFLICT_REPLACE)
        db.delete("samples","at<?",arrayOf((sample.at-90L*24*3600000).toString()))
        db.execSQL("DELETE FROM samples WHERE speaker=? AND at < (SELECT at FROM samples WHERE speaker=? ORDER BY at DESC LIMIT 1 OFFSET 29999)",arrayOf(address,address))
    }
    fun read(address:String,now:Long):List<BatterySample>{
        val list=mutableListOf<BatterySample>()
        readableDatabase.rawQuery("SELECT at,percent,mode,volume FROM samples WHERE speaker=? AND at<=? ORDER BY at",arrayOf(address,now.toString())).use{c->while(c.moveToNext())list.add(BatterySample(c.getLong(0),c.getInt(1),c.getInt(2),c.getInt(3)))}
        return list
    }
}
