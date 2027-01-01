package com.example.cleaner
import android.content.*
class TestRun : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { val a = Phone(c).apps(System.currentTimeMillis()).cache
  android.util.Log.i("TESTRUN", "ready=${CacheService.ready} ${a.map { it.label to it.size }}"); CacheService.clean(a) } }
