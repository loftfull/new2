package com.inspira.app.recovery

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[35])
class ImageEraseMaskTest {
    private fun selection() = ImageEraseMask(listOf(ImageEraseStroke(listOf(listOf(ErasePoint(.5f,.5f))), .12f)))
    private fun bitmap(width:Int,height:Int,color:Int) = Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888).apply { eraseColor(color) }

    @Test fun fitCoordinatesExcludePortraitLetterboxAndMapToTheOriginalImage() {
        val bounds=erasePhotoBounds(320f,240f,100,200)
        assertEquals(100f,bounds.left,0f);assertEquals(220f,bounds.right,0f)
        assertNull(erasePointAt(Offset(50f,120f),bounds))
        val center = requireNotNull(erasePointAt(bounds.center, bounds))
        assertEquals(.5f, center.x, .00001f)
        assertEquals(.5f, center.y, .00001f)
        assertEquals(ErasePoint(1f,1f),erasePointAt(bounds.bottomRight,bounds))
    }

    @Test fun transparentMaskDoesNotConnectSeparatedSegmentsAcrossImagePadding() {
        val stroke=ImageEraseStroke(listOf(listOf(ErasePoint(.2f,.2f),ErasePoint(.3f,.2f)),listOf(ErasePoint(.8f,.8f))), .05f)
        val mask=renderEraseMask(ImageEraseMask(listOf(stroke)),100,100)
        try {
            assertEquals(0,Color.alpha(mask.getPixel(20,20)))
            assertEquals(0,Color.alpha(mask.getPixel(80,80)))
            assertEquals(255,Color.alpha(mask.getPixel(55,50)))
            assertEquals(255,Color.alpha(mask.getPixel(0,0)))
        } finally { mask.recycle() }
    }

    @Test fun compositePreservesEveryUnselectedPixelEvenIfAiChangesTheEntireImage() {
        val original=bitmap(100,80,Color.BLUE);val generated=bitmap(100,80,Color.RED)
        val mask=renderEraseMask(selection(),100,80)
        try {
            val result=compositeEraseResult(original,generated,mask)
            try {
                assertEquals(Color.RED,result.getPixel(50,40))
                for(y in 0 until 80)for(x in 0 until 100)if(Color.alpha(mask.getPixel(x,y))==255)
                    assertEquals("Unselected pixel($x,$y)",original.getPixel(x,y),result.getPixel(x,y))
                assertEquals(Color.BLUE,original.getPixel(50,40))
                assertFalse(generated.isRecycled)
            } finally { result.recycle() }
        } finally { original.recycle();generated.recycle();mask.recycle() }
    }

    @Test fun featheredSelectionHandlesTransparentOriginalWithoutDarkeningTheEdit() {
        val original=bitmap(8,8,Color.TRANSPARENT);val generated=bitmap(8,8,Color.GREEN)
        val mask=bitmap(8,8,Color.WHITE).apply { setPixel(4,4,Color.argb(127,255,255,255)) }
        try {
            val result=compositeEraseResult(original,generated,mask)
            try {val color=result.getPixel(4,4);assertEquals(128,Color.alpha(color));assertEquals(255,Color.green(color));assertEquals(0,Color.red(color))}
            finally { result.recycle() }
        } finally { original.recycle();generated.recycle();mask.recycle() }
    }

    @Test fun squarePaddingAndInverseCropKeepPortraitLandscapeAndPanoramaFrames() {
        for((width,height) in listOf(90 to 160,160 to 90,300 to 50)) {
            val original=bitmap(width,height,Color.BLUE);val mask=renderEraseMask(selection(),width,height)
            val api=prepareSquareEraseInput(original,mask,1024);val generated=bitmap(512,512,Color.RED)
            try {
                assertEquals(1024,api.image.width);assertEquals(1024,api.mask.height)
                assertEquals(255,Color.alpha(api.mask.getPixel(0,0)))
                assertEquals(0,Color.alpha(api.mask.getPixel(api.left + api.width / 2, api.top + api.height / 2)))
                val restored=restoreSquareEraseResult(generated,api)
                try {
                    assertEquals(width,restored.width);assertEquals(height,restored.height)
                    val result=compositeEraseResult(original,restored,mask)
                    try {assertEquals(Color.BLUE,result.getPixel(0,0));assertEquals(Color.RED,result.getPixel(width/2,height/2))}
                    finally {result.recycle()}
                } finally {restored.recycle()}
            } finally {api.recycle();original.recycle();mask.recycle();generated.recycle()}
        }
    }

    @Test fun invalidProviderFramingIsRejectedWithoutMutatingOriginal() {
        val original=bitmap(40,20,Color.BLUE);val mask=renderEraseMask(selection(),40,20)
        val api=prepareSquareEraseInput(original,mask,64);val generated=bitmap(100,50,Color.RED)
        try {
            assertThrows(IllegalArgumentException::class.java) {restoreSquareEraseResult(generated,api)}
            assertEquals(Color.BLUE,original.getPixel(20,10))
            assertFalse(original.isRecycled)
        } finally {api.recycle();original.recycle();mask.recycle();generated.recycle()}
    }

    @Test fun multipartUsesDocumentedMaskModelSamePngFormatAndExplicitSquareSize() {
        val context=ApplicationProvider.getApplicationContext<android.content.Context>()
        val image=File.createTempFile("erase-body-image", ".png",context.cacheDir)
        val mask=File.createTempFile("erase-body-mask", ".png",context.cacheDir)
        val source=bitmap(90,160,Color.BLUE);val raster=renderEraseMask(selection(),90,160)
        val input=prepareSquareEraseInput(source,raster)
        try {
            image.outputStream().use {input.image.compress(Bitmap.CompressFormat.PNG,100,it)}
            mask.outputStream().use {input.mask.compress(Bitmap.CompressFormat.PNG,100,it)}
            val body=AiImageEdit.editBody(image,"image/png","Убрать объект",mask,AiImageEdit.eraseModel,"1024x1024")
            fun field(name:String)=body.parts.single {it.headers?.get("Content-Disposition")?.contains("name=\"$name\"")==true}
            fun text(name:String)=Buffer().also {field(name).body.writeTo(it)}.readUtf8()
            assertEquals("gpt-image-2.5-sunburst",text("model"));assertEquals("1024x1024",text("size"))
            assertEquals("png",text("output_format"));assertEquals("image/png",field("mask").body.contentType().toString())
            assertEquals("image/png",field("image[]").body.contentType().toString())
            assertEquals(1024,input.mask.width);assertTrue(input.mask.hasAlpha())
            assertEquals(0,Color.alpha(input.mask.getPixel(512,512)))
            assertEquals("gpt-image-2",AiImageEdit.model) // General editing keeps its existing model.
        } finally {input.recycle();source.recycle();raster.recycle();image.delete();mask.delete()}
    }

    @Test fun emptySelectionIsRejectedBeforeOpeningSourceOrSendingARequest() {
        val context=ApplicationProvider.getApplicationContext<android.content.Context>()
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                AiImageEdit.erase(context.cacheDir,File(context.cacheDir,"nonexistent-erase-source"),"not-sent","",ImageEraseMask())
            }
        }
    }

    @Test fun missingKeyCleansTemporaryMasksAndKeepsTheSourceFile() {
        val context=ApplicationProvider.getApplicationContext<android.content.Context>()
        val directory=File(context.cacheDir,"erase-cleanup-${System.nanoTime()}").apply {mkdirs()}
        val file=File(directory,"source.png")
        val source=bitmap(100,80,Color.BLUE)
        try {
            file.outputStream().use {source.compress(Bitmap.CompressFormat.PNG,100,it)}
            val before=file.readBytes()
            assertThrows(IllegalArgumentException::class.java) { runBlocking { AiImageEdit.erase(directory,file,"","",selection()) } }
            assertArrayEquals(before,file.readBytes())
            assertEquals(listOf("source.png"),directory.listFiles()!!.map {it.name})
        } finally {source.recycle();directory.deleteRecursively()}
    }
}
