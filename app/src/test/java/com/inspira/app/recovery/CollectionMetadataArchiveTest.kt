package com.inspira.app.recovery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class CollectionMetadataArchiveTest {
    private lateinit var context:Context
    private lateinit var store:LibraryStore
    @Before fun setup(){context=ApplicationProvider.getApplicationContext();context.deleteDatabase("recovery-library.db");store=LibraryStore(context)}
    @After fun close(){store.close()}
    private val rule=CollectionRule(topic="AI",source="Instagram",format="Фото",tag="saved",favoritesOnly=true)
    private fun settings(id:String)=store.readableDatabase.rawQuery("SELECT settings FROM collections WHERE id=?",arrayOf(id)).use{assertTrue(it.moveToFirst());CollectionSettings.parse(it.getString(0))}
    private fun saveSettings(id:String,value:CollectionSettings){store.writableDatabase.execSQL("UPDATE collections SET settings=? WHERE id=?",arrayOf(value.encode(),id));store.refresh()}
    private fun archive()=ByteArrayOutputStream().also(store::exportArchive).toByteArray()
    private fun fresh(){store.close();context.deleteDatabase("recovery-library.db");store=LibraryStore(context)}
    private fun changeManifest(bytes:ByteArray,change:(JSONObject)->Unit):ByteArray{
        val files=linkedMapOf<String,ByteArray>();java.util.zip.ZipInputStream(bytes.inputStream()).use{z->while(true){val e=z.nextEntry?:break;files[e.name]=z.readBytes()}}
        val doc=JSONObject(files.getValue("library.json").toString(Charsets.UTF_8));change(doc);files["library.json"]=doc.toString().toByteArray(Charsets.UTF_8)
        return ByteArrayOutputStream().also{out->java.util.zip.ZipOutputStream(out).use{z->files.forEach{(n,b)->z.putNextEntry(java.util.zip.ZipEntry(n));z.write(b);z.closeEntry()}}}.toByteArray()
    }
    @Test fun metadataAndRuleRoundTripWithChildBeforeParent(){
        val parent=store.createCollection("Parent");val child=store.createCollection("Child",parentId=parent,rule=rule)
        store.setCollectionPinned(child,true);assertTrue(settings(child).pinned)
        val expected=CollectionSettings(parentId=parent,pinned=true,position=42,rule=rule);saveSettings(child,expected)
        val bytes=changeManifest(archive()){it.put("recoveryCollections",JSONArray(it.getJSONArray("recoveryCollections").objects().reversed()))}
        fresh();store.importArchive(bytes.inputStream())
        assertEquals(expected,settings(child));assertEquals(rule,settings(child).rule)
        assertEquals(null,settings(parent).parentId)
    }
    @Test fun newChildRemapsParentAliasWhileExistingLocalMetadataWins(){
        val parent=store.createCollection("Parent");val child=store.createCollection("Child",parentId=parent,rule=rule)
        saveSettings(child,CollectionSettings(parentId=parent,pinned=true,position=7,rule=rule));val bytes=archive();fresh()
        val localParent=store.createCollection("Parent");val local=CollectionSettings(parentId=null,pinned=true,position=99,rule=CollectionRule(topic="Local private topic"));saveSettings(localParent,local)
        store.importArchive(bytes.inputStream())
        assertEquals(local,settings(localParent));assertEquals(localParent,settings(child).parentId)
        assertEquals(rule,settings(child).rule);assertTrue(settings(child).pinned);assertEquals(7L,settings(child).position)
        val before=store.collections.value;assertEquals(0,store.importArchive(bytes.inputStream()));assertEquals(before,store.collections.value)
    }
    @Test fun existingChildSettingsNeverFollowArchivedHierarchyOrRules(){
        val parent=store.createCollection("Parent");store.createCollection("Child",parentId=parent,rule=rule);val bytes=archive();fresh()
        store.createCollection("Parent");val other=store.createCollection("Other local parent");val localChild=store.createCollection("Child",parentId=other)
        val local=CollectionSettings(parentId=other,pinned=true,position=11,rule=CollectionRule(tag="private"));saveSettings(localChild,local)
        store.importArchive(bytes.inputStream());assertEquals(local,settings(localChild))
    }
    @Test fun missingParentAndCycleFailWithoutPartialCollectionsOrMaterialWrites(){
        val parent=store.createCollection("Parent");val child=store.createCollection("Child",parentId=parent);val bytes=archive();fresh()
        val id=store.saveUrl("https://example.org/retained-metadata");store.edit(id){it.put("note","private")};store.createCollection("Untouched")
        val beforeCollections=store.collections.value;val before=store.find(id)!!.json.toString()
        for(invalid in listOf(CollectionSettings(parentId="missing"),CollectionSettings(parentId=child))){
            val bad=changeManifest(bytes){root->root.getJSONArray("recoveryCollections").objects().single{it.text("id")==child}.put("settings",invalid.encode())}
            assertThrows(Exception::class.java){store.importArchive(bad.inputStream())}
            assertEquals(beforeCollections,store.collections.value);assertEquals(before,store.find(id)!!.json.toString())
        }
    }
    @Test fun legacyCollectionsWithoutSettingsRestoreAsFlatDefaults(){
        store.createCollection("Legacy");val bytes=changeManifest(archive()){root->root.getJSONArray("recoveryCollections").objects().forEach{it.remove("settings")}}
        fresh();store.importArchive(bytes.inputStream())
        assertEquals(CollectionSettings(),settings(store.collections.value.single().id))
    }
    @Test fun archiveWithExplicitSmartManualMembershipIsRejectedAtomically(){
        val id=store.saveUrl("https://example.org/manual-membership");val collection=store.createCollection("Manual",materialId=id)
        val bytes=changeManifest(archive()){root->root.getJSONArray("recoveryCollections").objects().single{it.text("id")==collection}.put("settings",CollectionSettings(rule=rule).encode())}
        fresh();assertThrows(Exception::class.java){store.importArchive(bytes.inputStream())}
        assertTrue(store.collections.value.isEmpty());assertTrue(store.entries.value.isEmpty())
    }
    @Test fun legacyManualMembershipNeverOverridesAnExistingLocalSmartCollection(){
        val id=store.saveUrl("https://example.org/legacy-smart-alias");store.createCollection("Legacy alias",materialId=id)
        val bytes=changeManifest(archive()){root->root.getJSONArray("recoveryCollections").objects().forEach{it.remove("settings")}}
        fresh();val smart=store.createCollection("Legacy alias",rule=rule);val before=settings(smart)
        store.importArchive(bytes.inputStream());assertEquals(before,settings(smart))
        assertEquals(0,store.readableDatabase.rawQuery("SELECT COUNT(*) FROM collection_members WHERE collection_id=?",arrayOf(smart)).use{it.moveToFirst();it.getInt(0)})
        assertEquals(1,store.entries.value.size)
    }

}
