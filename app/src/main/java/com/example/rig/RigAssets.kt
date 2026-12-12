package com.example.rig

import android.content.res.AssetManager

/** Where Starai's rig lives in the app's assets (written by art/starai-rig/tools/export_app_rig.py). */
object RigAssets {
    const val ROOT = "rig"

    fun shared(assets: AssetManager): RigShared = RigShared.parse(read(assets, "$ROOT/shared.json"))

    fun pose(assets: AssetManager, outfit: String): RigPose = RigPose.parse(read(assets, "$ROOT/outfits/$outfit/pose.json"))

    /** The outfits that have a rig (one folder each under assets/rig/outfits/). */
    fun outfits(assets: AssetManager): List<String> = assets.list("$ROOT/outfits").orEmpty().sorted()

    fun layerPath(outfit: String, layer: RigLayer) = "$ROOT/outfits/$outfit/${layer.file}"

    private fun read(assets: AssetManager, path: String) = assets.open(path).use { it.readBytes().decodeToString() }
}
