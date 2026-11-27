package com.bedirai.neuroatlas

import android.app.Application
import com.pico.spatial.ui.foundation.dsl.launch

class SpatialNeuroApp : Application() {
    override fun onCreate() {
        super.onCreate()
        launch(::neuroMainApp)
    }
}
