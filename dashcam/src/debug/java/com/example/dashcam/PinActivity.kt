package com.example.dashcam
import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.os.Bundle
class PinActivity : Activity() { override fun onCreate(b: Bundle?) { super.onCreate(b)
  println("PIN " + AppWidgetManager.getInstance(this).requestPinAppWidget(ComponentName(this, DashcamWidget::class.java), null, null)) } }
