package com.inspira.app.recovery

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class LocalPhotoSelectionTest {
    @Test fun tapSelectsOnlyTheConnectedPatchAtAnyOutputSize() {
        val photo = Bitmap.createBitmap(100, 60, Bitmap.Config.ARGB_8888)
        try {
            paintExample(photo)
            val region = requireNotNull(selectConnectedPhotoColors(photo, ErasePoint(.2f, .5f)))
            val mask = renderEraseMask(ImageEraseMask(region = region), 200, 120)
            try {
                assertEquals(0, Color.alpha(mask.getPixel(40, 60)))
                assertEquals(255, Color.alpha(mask.getPixel(100, 60)))
                assertEquals(255, Color.alpha(mask.getPixel(160, 60)))
                assertEquals(255, Color.alpha(mask.getPixel(40, 110)))
            } finally { mask.recycle() }
        } finally { photo.recycle() }
    }

    @Test fun uniformAndTransparentTapsDoNotOfferAWholePhotoForErasure() {
        val photo = Bitmap.createBitmap(1600, 300, Bitmap.Config.ARGB_8888)
        try {
            assertNull(selectConnectedPhotoColors(photo, ErasePoint(.25f, .25f)))
            photo.eraseColor(Color.GRAY)
            assertNull(selectConnectedPhotoColors(photo, ErasePoint(.25f, .25f)))
        } finally { photo.recycle() }
    }

    @Test fun removingAndAddingPixelsAppliesInStrokeOrderOnPreviewAndUpload() {
        val photo = Bitmap.createBitmap(100, 60, Bitmap.Config.ARGB_8888)
        val overlay = Bitmap.createBitmap(100, 60, Bitmap.Config.ARGB_8888)
        try {
            paintExample(photo)
            val region = requireNotNull(selectConnectedPhotoColors(photo, ErasePoint(.2f, .5f)))
            val subtract = ImageEraseStroke(listOf(listOf(ErasePoint(.2f, .5f))), .09f, subtract = true)
            val paint = ImageEraseStroke(listOf(listOf(ErasePoint(.2f, .5f))), .03f)
            val selection = ImageEraseMask(listOf(subtract, paint), region)
            val uploaded = renderEraseMask(selection.snapshot(), 100, 60)
            val undone = renderEraseMask(selection.undo(), 100, 60)
            try {
                drawEraseSelection(Canvas(overlay), selection, 100f, 60f, Color.RED)
                assertEquals(0, Color.alpha(uploaded.getPixel(20, 30)))
                assertEquals(255, Color.alpha(overlay.getPixel(20, 30)))
                assertEquals(255, Color.alpha(uploaded.getPixel(23, 30)))
                assertEquals(0, Color.alpha(overlay.getPixel(23, 30)))
                assertEquals(255, Color.alpha(undone.getPixel(20, 30)))
                assertTrue(selection.undo().undo().hasSelection)
                assertFalse(selection.undo().undo().undo().hasSelection)
            } finally { uploaded.recycle(); undone.recycle() }
        } finally { photo.recycle(); overlay.recycle() }
    }

    private fun paintExample(photo: Bitmap) {
        val pixels = IntArray(photo.width * photo.height) { index ->
            val x = index % photo.width
            val y = index / photo.width
            if ((x in 10..30 || x in 70..90) && y in 15..45) Color.rgb(240, 110, 49) else Color.rgb(14, 49, 82)
        }
        photo.setPixels(pixels, 0, photo.width, 0, 0, photo.width, photo.height)
    }
}
