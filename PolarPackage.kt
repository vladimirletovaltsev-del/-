package com.polartracker2 // <-- ПРОВЕРЬ, чтобы совпадало с твоим пакетом

import com.facebook.react.ReactPackage
import com.facebook.react.bridge.NativeModule
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.uimanager.ViewManager

class PolarPackage : ReactPackage {

    // Этот метод регистрирует логические модули (то, что нам нужно)
    override fun createNativeModules(reactContext: ReactApplicationContext): List<NativeModule> {
        val modules = ArrayList<NativeModule>()

        // Кладём наш "инструмент" в список
        modules.add(PolarModule(reactContext))

        return modules
    }

    // Этот метод регистрирует UI компоненты (нам пока не нужно, возвращаем пустой список)
    override fun createViewManagers(reactContext: ReactApplicationContext): List<ViewManager<*, *>> {
        return emptyList()
    }
}