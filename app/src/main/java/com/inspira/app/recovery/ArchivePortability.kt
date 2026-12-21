package com.inspira.app.recovery

import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

private val PortableAttachmentMaps = setOf("recoveryMediaOcr", "recoveryMediaOcrHistory", OCR_VERSIONS_KEY,
    "recoveryImageFraming", "recoveryVideoTranscripts")

internal data class ArchiveMergeConflict(
    val kind:String,val archiveId:String,val localId:String,val title:String,val fields:List<String>,
)
internal data class ArchiveImportReport(
    val imported:Int=0,val visibleImported:Int=0,val enriched:Int=0,val skipped:Int=0,
    val historiesMerged:Int=0,val collectionsImported:Int=0,val conflicts:List<ArchiveMergeConflict> = emptyList(),
    val tagAliasesImported: Int = 0,
    val topicAppearanceImported: Boolean = false,
    val topicAppearancePending: Boolean = false,
)
internal class ArchiveMergeConflictException(val report:ArchiveImportReport):IllegalStateException(
    if(report.conflicts.any { it.kind=="archive" })
        "Архив содержит несколько конфликтующих версий одного источника. Импорт не выполнен. Сохраните исходный ZIP и разделите версии в источнике; новый проект не устранит эту неоднозначность."
    else "В архиве есть отличающиеся данные (${report.conflicts.size}). Текущий проект не изменён. Сохраните архив в отдельный проект, чтобы оставить обе версии.",
)

/** Reader override presence is authored intent, including an explicitly deleted body. */
internal fun canEnrichFromArchive(entry:LibraryEntry):Boolean = entry.attachments.isNotEmpty() ||
    entry.readerBody.isNotBlank() || entry.json.has("recoveryVideoTranscripts") || entry.hasReaderBodyOverride

private val PortableOperationalFields=setOf("id","savedAt","state","error","recoveryEditedAt","recoveryImportRevision", ConfirmedImportTagsKey,
    "recoveryImportScheduledRevision","recoveryDownloadHistory","recoveryPartOriginSnapshot")
private val PortableReferenceFields=setOf("attachmentId","sourceAttachmentId","previewAttachmentId","articleCoverId",
    "recoverySnapshotAttachmentId","sourceVideoId","posterAttachmentId","instagramOriginalIds","publicationContentIds")

/** An Instagram archive may store the same publication under /p, /reel or /tv. */
internal fun archiveSourceIdentity(url: String): String = instagramPostIdentity(url)?.let { (_, code) ->
    "https://www.instagram.com/p/$code/"
} ?: canonicalUrl(url)

/** Compare content/protected metadata; storage paths, IDs and operational timestamps are not authored edits. */
private fun portableRecord(entry:LibraryEntry, noteMaterialIds: List<String> = entry.noteMaterialIds):JSONObject {
    val candidates=entry.attachments.groupBy { it.text("id") }.filterValues { it.size==1 }.mapValues { (_,assets)->
        val asset=assets.single()
        "media:${asset.text("sha256").lowercase()}:${asset.text("role").ifBlank { "CONTENT" }}:${asset.optLong("sourceTimeMs",-1)}"
    }
    val tokenCounts=candidates.values.groupingBy { it }.eachCount()
    val aliases=candidates.filterValues { tokenCounts[it]==1 }.toMutableMap()
    val origin=entry.json.optJSONObject("recoveryPartOrigin")
    if(origin!=null&&origin.text("sha256").isNotBlank()&&origin.text("attachmentId").isNotBlank()&&origin.text("attachmentId") !in candidates)
        aliases[origin.text("attachmentId") ]="source:${origin.text("sha256").lowercase()}"
    fun link(value:String):String=runCatching{archiveSourceIdentity(value)}.getOrDefault(value)
    fun normalized(value:Any?,key:String="",context:String=""):Any? = when(value){
        null,JSONObject.NULL->JSONObject.NULL
        is JSONArray->JSONArray().apply{for(i in 0 until value.length())put(normalized(value.opt(i),key,context))}
        is JSONObject->JSONObject().apply{
            for(field in value.keys().asSequence().toList().sorted()){
                if(context=="root"&&(field in PortableOperationalFields||field.startsWith("recoveryAuto")))continue
                if(context=="attachment"&&field=="fileName"){
                    val name=value.text(field);val sha=value.text("sha256")
                    if(value.text("displayName").isNotBlank()||name.startsWith(sha)||name.startsWith("restored-"))continue
                }
                if(field in setOf("fetchedAt","resolvedAt","downloadedAt")&&context!="root")continue
                val nextContext=when{
                    context=="root"&&field=="attachments"->"attachment"
                    field=="recoveryPartOrigin"->"origin"
                    field=="recoveryImageReplacements"->"replacement-map"
                    PortableAttachmentMaps.contains(field) -> "references"
                    else->context.takeUnless{it=="root"}.orEmpty()
                }
                val outputKey=if(context in setOf("references","replacement-map"))aliases[field]?:field.substringBeforeLast(':').let{prefix->
                    aliases[prefix]?.let{mapped->"$mapped:${field.substringAfterLast(':')}"}?:field
                }else field
                if(context=="origin"&&field=="materialId"){
                    put(field,"source:${link(value.text("url"))}:${value.text("sha256").lowercase()}")
                }else if(context=="origin"&&field=="attachmentId"&&value.text("sha256").isNotBlank()){
                    put(field,"source:${value.text("sha256").lowercase()}")
                }else if(context=="attachment"&&field=="id")put(field,aliases[value.text(field)]?:value.text(field))
                else put(outputKey,normalized(value.opt(field),field,nextContext))
            }
        }
        is String->when{
            key in PortableReferenceFields||context=="replacement-map"->aliases[value]?:value
            key in setOf("sha256","sourceSha256")->value.lowercase()
            key in setOf("sourceUrl","url")->link(value)
            key=="originalText"&&runCatching{archiveSourceIdentity(value)==archiveSourceIdentity(entry.url)}.getOrDefault(false)->link(value)
            key=="originUrl"&&isInstagramMediaUrl(value)->runCatching{val u=URI(value);"${u.scheme}://${u.host}${u.rawPath}"}.getOrDefault(value)
            else->value
        }
        else->value
    }
    val record=JSONObject(entry.json.toString())
    stripImportAiApproval(record)
    if (noteMaterialIds.isEmpty()) record.remove(NoteMaterialsKey) else record.putNoteMaterials(noteMaterialIds)
    if(!record.has("favorite"))record.put("favorite",false)
    if(!record.has("readLater"))record.put("readLater",false)
    if(!record.has("note"))record.put("note","")
    if(!record.has("tags"))record.put("tags",JSONArray())
    return normalized(record,context="root") as JSONObject
}
private fun portableSame(a:Any?,b:Any?):Boolean=when{
    a is JSONObject&&b is JSONObject->{val keys=a.keys().asSequence().toSet();keys==b.keys().asSequence().toSet()&&keys.all{portableSame(a.opt(it),b.opt(it))}}
    a is JSONArray&&b is JSONArray->a.length()==b.length()&&(0 until a.length()).all{portableSame(a.opt(it),b.opt(it))}
    a is Number&&b is Number->a.toString()==b.toString()
    else->a==b
}

internal fun portableArchiveConflicts(
    db:SQLiteDatabase,records:List<LibraryEntry>,deletedIds:Set<String>,collections:List<JSONObject>,
    materialMap:Map<String,String>,isEmptyLink:(LibraryEntry)->Boolean,
):List<ArchiveMergeConflict>{
    val conflicts=mutableListOf<ArchiveMergeConflict>()
    fun localExists(id: String): Boolean = db.rawQuery("SELECT 1 FROM materials WHERE id=?", arrayOf(id))
        .use { it.moveToFirst() }
    for(aliases in records.filter { it.url.isNotBlank() }.groupBy { archiveSourceIdentity(it.url) }.values){
        if(aliases.size<2)continue
        val first=aliases.first();val baseline=portableRecord(first)
        for(alias in aliases.drop(1)){
            val other=portableRecord(alias)
            val fields=(baseline.keys().asSequence().toSet()+other.keys().asSequence().toSet())
                .filter { !portableSame(baseline.opt(it),other.opt(it)) }.sorted().toMutableList()
            if((first.id in deletedIds)!=(alias.id in deletedIds))fields.add(0,"deleted")
            if(fields.isNotEmpty())conflicts+=ArchiveMergeConflict("archive",alias.id,first.id,alias.title.take(120),fields.distinct().take(32))
        }
    }
    if(conflicts.isNotEmpty())return conflicts
    for(incoming in records){
        val target=materialMap[incoming.id]?:incoming.id
        val local=db.rawQuery("SELECT payload,deleted FROM materials WHERE id=?",arrayOf(target)).use{c->
            if(c.moveToFirst())LibraryEntry(JSONObject(c.getString(0))) to (c.getLong(1)>0) else null
        }?:continue
        val fields=mutableListOf<String>()
        if(local.second!=(incoming.id in deletedIds))fields+="deleted"
        val before=portableRecord(local.first)
        val archived=portableRecord(incoming, archivedNoteMaterialIds(incoming, materialMap, ::localExists))
        val keys=before.keys().asSequence().toSet()+archived.keys().asSequence().toSet()
        val allowedContent=if(!local.second&&incoming.id !in deletedIds&&isEmptyLink(local.first)&&canEnrichFromArchive(incoming))setOf(
            "attachments","webPublication","publication","externalPublication","originalText","recoverySnapshotAttachmentId",
            "recoveryMediaOcr","recoveryMediaOcrHistory",OCR_VERSIONS_KEY,"recoveryImageReplacements","recoveryReadingText",
            READER_LITERAL_EDIT_KEY,"recoveryHiddenMedia",
            POST_PROOFREAD_KEY,
            "ocr","recoveryImageFraming","recoveryVideoTranscripts",
        )else emptySet()
        fields+=keys.filter{it !in allowedContent&&!portableSame(before.opt(it),archived.opt(it))}.sorted()
        if(fields.isNotEmpty())conflicts+=ArchiveMergeConflict("material",incoming.id,target,incoming.title.take(120),fields.distinct().take(32))
    }
    val collectionMap=collections.associate{row->
        val candidates=db.rawQuery("SELECT id FROM collections WHERE id=? OR name=?",arrayOf(row.text("id"),row.text("name"))).use{c->buildList{while(c.moveToNext())add(c.getString(0))}}
        row.text("id") to (candidates.singleOrNull()?:row.text("id"))
    }
    for(incoming in collections){
        val id=collectionMap.getValue(incoming.text("id"))
        val local=db.rawQuery("SELECT name,cover,settings FROM collections WHERE id=?",arrayOf(id)).use{c->
            if(c.moveToFirst())Triple(c.getString(0),CollectionCover.parse(c.getString(1)),CollectionSettings.parse(c.getString(2)))else null
        }?:continue
        val settings=CollectionSettings.parse(incoming.text("settings"));val parent=settings.parentId?.let{collectionMap[it]?:it}
        val localOrder = if (local.third.materialOrder.isEmpty()) emptyList() else {
            val linked = db.rawQuery("SELECT material_id FROM collection_members WHERE collection_id=?", arrayOf(id)).use { cursor ->
                buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) }
            }
            local.third.materialOrder.filter(linked::contains)
        }
        val fields=buildList{
            if(local.first!=incoming.text("name"))add("name")
            if(local.second!=CollectionCover.parse(incoming.text("cover")))add("cover")
            if(local.third.copy(materialOrder=localOrder)!=settings.copy(parentId=parent, materialOrder=settings.materialOrder.mapNotNull(materialMap::get).distinct()))add("settings")
        }
        if(fields.isNotEmpty())conflicts+=ArchiveMergeConflict("collection",incoming.text("id"),id,incoming.text("name").take(120),fields)
    }
    return conflicts
}
