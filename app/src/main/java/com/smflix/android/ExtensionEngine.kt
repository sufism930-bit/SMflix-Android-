package com.smflix.android

import com.smflix.android.core.network.RemoteHttpPolicy
import com.smflix.android.data.addons.ApertureAddonAdapter
import com.smflix.android.domain.addons.AddonCategory
import com.smflix.android.domain.addons.AddonStream
import com.smflix.android.domain.addons.AddonHealthStatus
import com.smflix.android.domain.addons.AddonProviderHealth
import com.smflix.android.domain.addons.AddonProviderDiagnostic
import com.smflix.android.domain.addons.AddonSubtitle
import com.smflix.android.domain.addons.AddonRuntimeEvent
import com.smflix.android.data.addons.AddonRuntimeMappers
import com.smflix.android.data.addons.AddonRuntimeEventBus
import com.smflix.android.data.addons.AddonRuntimeMappers.toExtensionModel

import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Unified extension engine. Remote JS runs only when an individual provider is explicitly
 * enabled and Safe Mode is off; execution is delegated to the isolated QuickJS service.
 * ZIP/CS3 packages remain quarantined and are never loaded as executable code.
 */
object ExtensionEngine {
    const val REQUEST_TIMEOUT_MS = 6_000

    enum class Format { MANIFEST, REPOSITORY, JS_QUARANTINED, PACKAGE_QUARANTINED }
    enum class Category { STREAMS, CATALOGS, SUBTITLES, METADATA, OTHER }
    enum class Health { UNKNOWN, ONLINE, OFFLINE, PAUSED, QUARANTINED }

    data class CatalogItem(val id:String, val title:String, val poster:String?=null, val type:String?=null,
        val year:Int?=null, val rating:Double?=null, val genre:List<String> = emptyList())
    data class Subtitle(val id:String?=null, val url:String, val lang:String?=null, val label:String?=null, val mimeType:String?=null, val headers:Map<String,String> = emptyMap())
    data class StreamSource(val name:String, val title:String, val url:String, val quality:String?=null,
        val type:String, val headers:Map<String,String> = emptyMap(), val subtitles:List<Subtitle> = emptyList())
    data class Provider(val id:String, val name:String, val version:String, val url:String, val format:Format,
        val categories:Set<Category>, val enabled:Boolean=true, val priority:Int=0, val health:Health=Health.UNKNOWN,
        val latencyMs:Long?=null, val manifest:JSONObject?=null, val repoEntry:JSONObject?=null,
        val repositoryUrl:String?=null)
    data class ApiSlot(val id:String, val name:String, val key:String="", val enabled:Boolean=true)
    data class Repository(val id:String, val name:String, val url:String, val version:String, val packageCount:Int, val updatedAt:Long)
    data class Log(val at:Long, val level:String, val source:String, val message:String)
    data class State(val providers:List<Provider>, val apis:List<ApiSlot>, val safeMode:Boolean, val logs:List<Log>,
        val repositories:List<Repository> = emptyList())

    private val lock=Any()
    private val providers= mutableListOf<Provider>()
    private val repositories= mutableListOf<Repository>()
    private val apis= mutableListOf(ApiSlot("tmdb","TMDB"),ApiSlot("omdb","OMDb"),ApiSlot("mdblist","MDBList"),
        ApiSlot("trakt","Trakt"),ApiSlot("anilist","AniList"),ApiSlot("simkl","SIMKL"))
    private val logs=CopyOnWriteArrayList<Log>()
    private val consecutiveFailures=mutableMapOf<String,Int>()
    private val successfulChecks=mutableMapOf<String,Int>()
    private val failedChecks=mutableMapOf<String,Int>()
    private val lastCheckedAt=mutableMapOf<String,Long>()
    @Volatile private var safeMode=false

    fun state()=synchronized(lock){ State(providers.sortedBy{it.priority},apis.toList(),safeMode,logs.toList(),repositories.toList()) }

    /** Neutral domain snapshot for one installed provider; credentials and raw manifests are excluded. */
    fun providerHealthContract(id:String):AddonProviderHealth?=synchronized(lock){
        val provider=providers.firstOrNull{it.id==id}?:return@synchronized null
        val successes=successfulChecks[id]?:0
        val failures=failedChecks[id]?:0
        AddonRuntimeMappers.run {
            provider.toContract(
                checkedAt=lastCheckedAt[id]?:0L,
                successCount=successes,
                totalChecks=successes+failures,
                consecutiveFailures=consecutiveFailures[id]?:0
            )
        }
    }

    /** Sanitized domain-facing diagnostic snapshot; legacy state/log APIs remain compatible. */
    fun providerDiagnosticsContracts(): List<AddonProviderDiagnostic> = synchronized(lock) {
        logs.map { entry ->
            AddonRuntimeMappers.run { entry.toContract() }
        }
    }

    /** Neutral snapshots for all installed providers, retaining current provider ordering. */
    fun providerHealthContracts():Map<String,AddonProviderHealth> = synchronized(lock){
        providers.sortedBy{it.priority}.associate { provider ->
            val successes=successfulChecks[provider.id]?:0
            val failures=failedChecks[provider.id]?:0
            provider.id to AddonRuntimeMappers.run {
                provider.toContract(
                    checkedAt=lastCheckedAt[provider.id]?:0L,
                    successCount=successes,
                    totalChecks=successes+failures,
                    consecutiveFailures=consecutiveFailures[provider.id]?:0
                )
            }
        }
    }
    fun setSafeMode(value:Boolean){ safeMode=value; log("INFO","core",if(value)"Safe Mode: external providers paused" else "Safe Mode disabled") }
    fun setApiKey(id:String,key:String)=synchronized(lock){ val i=apis.indexOfFirst{it.id==id}; if(i>=0) apis[i]=apis[i].copy(key=key.trim()) }
    fun setApiEnabled(id:String,value:Boolean)=synchronized(lock){ val i=apis.indexOfFirst{it.id==id}; if(i>=0) apis[i]=apis[i].copy(enabled=value) }
    fun setProviderEnabled(id:String,value:Boolean)=synchronized(lock){ val i=providers.indexOfFirst{it.id==id}; if(i>=0) providers[i]=providers[i].copy(enabled=value,health=if(value)Health.UNKNOWN else Health.PAUSED) }
    /** Records a per-lookup failure without silently disabling or removing the user's provider. */
    fun recordExternalProviderFailure(id:String,reason:String){ log("WARN",id,"Provider lookup failed: "+reason.take(400)) }
    fun setProvidersEnabledByUrl(url:String,value:Boolean):Int=synchronized(lock){
        val matching=providers.indices.filter{providers[it].url==url || providers[it].repositoryUrl==url}
        val affected=matching.filter{i->!value || providers[i].format==Format.MANIFEST}
        affected.forEach{i->
            providers[i]=providers[i].copy(enabled=value && providers[i].format==Format.MANIFEST,
                health=if(!value)Health.PAUSED else if(providers[i].format==Format.MANIFEST)Health.UNKNOWN else Health.QUARANTINED)
        }
        affected.size
    }
    fun deactivateAllProviders()=synchronized(lock){
        providers.indices.forEach{i->providers[i]=providers[i].copy(enabled=false,health=Health.PAUSED)}
    }
    fun removeProvidersByUrl(url:String)=synchronized(lock){ providers.removeAll{it.url==url || it.repositoryUrl==url} }
    fun reorder(id:String,newIndex:Int)=synchronized(lock){
        val sorted=providers.sortedBy{it.priority}.toMutableList(); val p=sorted.firstOrNull{it.id==id}?:return
        sorted.remove(p); sorted.add(newIndex.coerceIn(0,sorted.size),p); providers.clear()
        sorted.forEachIndexed{index,item->providers.add(item.copy(priority=index))}
    }

    /**
     * Flattens supported repository sections without allowing one section to hide another.
     * Scraper entries are indexed as metadata only; executable files remain quarantined.
     */
    internal fun repositoryEntries(json: JSONObject): JSONArray {
        val result = JSONArray()
        val sections = listOf("plugins", "providers", "scrapers", "addons", "extensions", "items", "sources", "packages")
        val containers = listOfNotNull(json, json.optJSONObject("data"))
        containers.forEach { container ->
            sections.forEach { section ->
                val entries = container.optJSONArray(section) ?: return@forEach
                for (index in 0 until entries.length()) {
                    val raw = entries.opt(index)
                    val entry = when (raw) {
                        is JSONObject -> JSONObject(raw.toString())
                        is String -> JSONObject().put("url", raw.trim())
                        else -> null
                    } ?: continue
                    entry.put("_smflixRepositorySection", section)
                    result.put(entry)
                }
            }
        }
        return result
    }

    /** Detects Stremio manifest, repository JSON, direct JS, ZIP or CS3 by URL and content. */
    fun install(source:String):List<Provider>{
        val url=source.trim()
        try {
            val parsed=URL(url)
            require(parsed.protocol.equals("https",true)||parsed.protocol.equals("http",true)){"Only HTTP(S) extension URLs are accepted"}
            require(parsed.userInfo==null){"URLs containing embedded credentials are not accepted"}
            require(parsed.query.orEmpty().split("&").none { it.substringBefore("=").lowercase().matches(Regex(".*(api[_-]?key|token|auth|secret|password).*")) }) {
                "Do not put credentials in extension URLs; configure credentials through a secure provider setting"
            }
            val lower=url.lowercase()
            if(lower.substringBefore('?').endsWith(".js")) return listOf(quarantine(url,Format.JS_QUARANTINED))
            if(lower.substringBefore('?').endsWith(".zip")||lower.substringBefore('?').endsWith(".cs3")) return listOf(quarantine(url,Format.PACKAGE_QUARANTINED))
            validateRemoteUrl(url)
            val json=fetchJson(url)
            if(isManifestPayload(url,json)) {
                synchronized(lock) {
                    repositories.removeAll{it.url==url}
                    providers.removeAll{it.repositoryUrl==url}
                }
                return listOf(installManifest(url,json))
            }
            return installRepository(url,json)
        } catch(e:Exception) {
            val reason=technicalReason(e)
            log("ERROR",url,"Install failed: $reason")
            AddonRuntimeEventBus.publish(AddonRuntimeEvent.ProviderCheckRecorded(url, false, null, reason))
            throw IllegalStateException(reason,e)
        }
    }

    /** Compatibility wrapper; detection rules live in the shared add-on detector. */
    internal fun isManifestPayload(url:String,json:JSONObject):Boolean =
        StremioManifestDetector.isManifestPayload(url,json)

    private fun installManifest(url:String,json:JSONObject,repositoryUrl:String?=null):Provider{
        val id=json.optString("id").ifBlank{"manifest_"+url.hashCode().toUInt().toString(16)}
        val resources=json.optJSONArray("resources")?:JSONArray()
        val catalogs=json.optJSONArray("catalogs")?:JSONArray()
        val cats=buildSet{
            for(i in 0 until resources.length()){
                val item=resources.opt(i); val name=if(item is JSONObject)item.optString("name") else item.toString()
                when(name.lowercase()){"stream"->add(Category.STREAMS);"catalog"->add(Category.CATALOGS);"meta"->add(Category.METADATA);"subtitles"->add(Category.SUBTITLES)}
            }
            if(catalogs.length()>0) add(Category.CATALOGS)
        }.ifEmpty{setOf(Category.OTHER)}
        val p=Provider(id,json.optString("name",id),json.optString("version","0.0.0"),url,Format.MANIFEST,cats,manifest=json,repositoryUrl=repositoryUrl)
        synchronized(lock){providers.removeAll{it.id==id};providers.add(p.copy(priority=providers.size))}
        log("INFO",id,"Manifest installed, version "+p.version); return p
    }

    /** Returns the child script/manifest reference declared by a repository entry. */
    internal fun repositoryEntryReference(entry:JSONObject):String =
        entry.optString("url").ifBlank{entry.optString("manifestUrl")}
            .ifBlank{entry.optString("providerUrl")}.ifBlank{entry.optString("scraperUrl")}
            .ifBlank{entry.optString("script")}
            .ifBlank{entry.optJSONObject("manifest")?.optString("url").orEmpty()}
            .ifBlank{entry.optString("manifest")}
            .ifBlank{entry.optString("file")}
            .ifBlank{entry.optString("filename")}
            .ifBlank{entry.optString("download")}
            .ifBlank{entry.optString("link")}

    private fun installRepository(url:String,json:JSONObject):List<Provider>{
        val list = repositoryEntries(json)
        require(list.length()>0) {
            "Repository JSON has no entries. Expected plugins, providers, scrapers, addons, extensions, items, sources or packages array."
        }
        val added=mutableListOf<Provider>()
        val seenIds=mutableSetOf<String>()
        var failed=0
        for(i in 0 until list.length()){
            val rawEntry=list.opt(i)
            val entry=when(rawEntry) {
                is JSONObject -> rawEntry
                is String -> {
                    if(rawEntry.isBlank()) {
                        failed++
                        log("WARN",url,"Repository entry #${i+1} is empty")
                        continue
                    }
                    JSONObject().put("url",rawEntry.trim())
                }
                else -> {
                    failed++
                    log("WARN",url,"Repository entry #${i+1} is not an object or URL string")
                    continue
                }
            }
            val child=repositoryEntryReference(entry)
            if(child.isBlank()){
                failed++
                log("WARN",url,"Repository entry #${i+1} (${entry.optString("name").ifBlank{"unnamed"}}) has no provider URL")
                continue
            }
            try {
                val resolved=URL(URL(url),child).toString()
                val resolvedUrl=validateRemoteUrl(resolved)
                require(resolvedUrl.userInfo==null){"Repository package URLs cannot contain embedded credentials"}
                require(resolvedUrl.query.orEmpty().split("&").none { it.substringBefore("=").lowercase().matches(Regex(".*(api[_-]?key|token|auth|secret|password).*")) }) {
                    "Repository package URLs cannot contain credential query parameters"
                }
                val id=entry.optString("id").ifBlank{"repo_"+resolved.hashCode().toUInt().toString(16)}
                seenIds.add(id)
                val lower=resolved.substringBefore('?').lowercase()
                val candidate:Provider = when {
                    lower.endsWith(".js")||lower.endsWith(".mjs") -> {
                        val previous=synchronized(lock){providers.firstOrNull{it.id==id}}
                        Provider(id,entry.optString("name",id),entry.optString("version","unknown"),resolved,
                            Format.JS_QUARANTINED,repositoryEntryCategories(entry),
                            enabled=previous?.enabled?:false,
                            health=if(previous?.enabled==true)Health.UNKNOWN else Health.QUARANTINED,
                            repoEntry=entry,repositoryUrl=url)
                    }
                    lower.endsWith(".zip")||lower.endsWith(".cs3") ->
                        Provider(id,entry.optString("name",id),entry.optString("version","unknown"),resolved,
                            Format.PACKAGE_QUARANTINED,setOf(Category.OTHER),enabled=false,health=Health.QUARANTINED,
                            repoEntry=entry,repositoryUrl=url)
                    else -> {
                        // Do not rely on filename extensions: many repositories publish extensionless manifest URLs.
                        val manifestJson=fetchJson(resolved)
                        val aperture=ApertureAddonAdapter.parse(entry,manifestJson)
                        if(aperture!=null) {
                            val safeProviderUrl=validateRemoteUrl(aperture.providerUrl).toString()
                            val newVersion=aperture.version
                            val previous=synchronized(lock){providers.firstOrNull{it.id==id}}
                            if(previous!=null&&compareVersions(newVersion,previous.version)<0) {
                                previous.copy(repositoryUrl=url,repoEntry=entry)
                            } else {
                                Provider(
                                    id=id,
                                    name=aperture.name,
                                    version=newVersion,
                                    url=safeProviderUrl,
                                    format=Format.JS_QUARANTINED,
                                    categories=aperture.categories.mapTo(mutableSetOf()) { capability ->
                                        when (capability) {
                                            AddonCategory.STREAMS -> Category.STREAMS
                                            AddonCategory.CATALOGS -> Category.CATALOGS
                                            AddonCategory.SUBTITLES -> Category.SUBTITLES
                                            AddonCategory.METADATA -> Category.METADATA
                                            AddonCategory.OTHER -> Category.OTHER
                                        }
                                    },
                                    enabled=false,
                                    health=Health.QUARANTINED,
                                    manifest=manifestJson,
                                    repoEntry=entry,
                                    repositoryUrl=url
                                )
                            }
                        } else if(isManifestPayload(resolved,manifestJson)){
                            val newVersion=entry.optString("version").ifBlank{manifestJson.optString("version","0.0.0")}
                            val previous=synchronized(lock){providers.firstOrNull{it.id==id}}
                            if(previous!=null&&compareVersions(newVersion,previous.version)<0) {
                                previous.copy(repositoryUrl=url,repoEntry=entry)
                            } else {
                                val installed=installManifest(resolved,manifestJson,url)
                                if(installed.id!=id) synchronized(lock){providers.removeAll{it.id==installed.id}}
                                installed.copy(id=id,name=entry.optString("name").ifBlank{installed.name},
                                    version=newVersion,repositoryUrl=url,repoEntry=entry,
                                    enabled=previous?.enabled?:true,health=if(previous?.enabled==false)Health.PAUSED else Health.UNKNOWN)
                            }
                        } else {
                            Provider(id,entry.optString("name",id),entry.optString("version","unknown"),resolved,
                                Format.PACKAGE_QUARANTINED,setOf(Category.OTHER),enabled=false,health=Health.QUARANTINED,
                                repoEntry=entry,repositoryUrl=url)
                        }
                    }
                }
                synchronized(lock){
                    val old=providers.firstOrNull{it.id==candidate.id}
                    if(old==null||compareVersions(candidate.version,old.version)>=0){
                        providers.removeAll{it.id==candidate.id}
                        providers.add(candidate.copy(priority=old?.priority?:providers.size))
                    }
                }
                added.add(candidate)
                val isAperture=candidate.repoEntry?.optString("ecosystem").equals("aperture",true)
                val section=candidate.repoEntry?.optString("_smflixRepositorySection").orEmpty()
                log(if(candidate.format==Format.MANIFEST)"INFO" else "WARN",id,
                    when {
                        candidate.format==Format.MANIFEST -> "Repository provider installed: ${candidate.name} v${candidate.version}"
                        isAperture -> "Aperture metadata indexed; provider JavaScript remains quarantined: ${candidate.name}"
                        section=="scrapers" -> "Scraper metadata indexed; executable scraper remains quarantined: ${candidate.name}"
                        else -> "Repository package quarantined (unsupported executable/package format): ${candidate.name}"
                    })
            } catch(e:Exception) {
                failed++
                val reason=technicalReason(e)
                log("ERROR",url,"Repository entry #${i+1} (${entry.optString("name").ifBlank{child}}) failed: $reason")
                AddonRuntimeEventBus.publish(AddonRuntimeEvent.ProviderCheckRecorded(url, false, null, reason))
            }
        }
        synchronized(lock){providers.removeAll{it.repositoryUrl==url && it.id !in seenIds}}
        val repositoryId=json.optString("id").ifBlank{"repository_"+url.hashCode().toUInt().toString(16)}
        val repository=Repository(repositoryId,json.optString("name").ifBlank{url.substringAfterLast('/')},
            url,json.optString("version","unknown"),list.length(),System.currentTimeMillis())
        synchronized(lock){repositories.removeAll{it.url==url};repositories.add(repository)}
        val manifestCount=added.count{it.format==Format.MANIFEST}
        val apertureCount=added.count{it.format==Format.JS_QUARANTINED&&it.repoEntry?.optString("ecosystem").equals("aperture",true)}
        val scraperCount=added.count{it.repoEntry?.optString("_smflixRepositorySection")=="scrapers"}
        log(if(failed>0)"WARN" else "INFO",url,
            "Repository indexed: ${list.length()} entries, $manifestCount declarative providers, $apertureCount Aperture metadata entries, $scraperCount scraper entries, $failed failed; executable packages remain quarantined")
        return added
    }

    /** Adds the exact technical failure to the local diagnostics log without exposing credentials. */
    fun recordFailure(source:String,error:Throwable) {
        val reason=technicalReason(error)
        log("ERROR",source,reason)
        AddonRuntimeEventBus.publish(AddonRuntimeEvent.ProviderCheckRecorded(source, false, null, reason))
    }

    private fun technicalReason(error:Throwable):String {
        val root=generateSequence(error as Throwable?) { it.cause }.lastOrNull() ?: error
        val detail=root.message?.takeIf{it.isNotBlank()} ?: error.message?.takeIf{it.isNotBlank()} ?: root.javaClass.simpleName
        return "${root.javaClass.simpleName}: $detail".take(500)
    }
    /** Re-fetches repository metadata and refreshes indexed package versions. */
    fun refreshRepository(url:String):List<Provider>{
        try {
            validateRemoteUrl(url)
            val json=fetchJson(url)
            if(isManifestPayload(url,json)) {
                synchronized(lock) {
                    repositories.removeAll{it.url==url}
                    providers.removeAll{it.repositoryUrl==url}
                }
                return listOf(installManifest(url,json))
            }
            return installRepository(url,json)
        } catch(e:Exception) {
            recordFailure(url,e)
            throw e
        }
    }

    fun removeRepository(url:String){
        synchronized(lock){
            repositories.removeAll{it.url==url}
            providers.removeAll{it.repositoryUrl==url}
        }
        log("INFO",url,"Repository removed from the repository index")
    }

    private fun quarantine(url:String,format:Format):Provider{
        val p=Provider("quarantine_"+url.hashCode().toUInt().toString(16),url.substringAfterLast('/'),"unknown",
            url,format,setOf(Category.OTHER),enabled=false,health=Health.QUARANTINED)
        synchronized(lock){providers.removeAll{it.id==p.id};providers.add(p.copy(priority=providers.size))}
        log("WARN",p.id,"Imported to quarantine; external code is not executed")
        return p
    }

    fun catalog(providerId:String,type:String,id:String?=null,extra:Map<String,String> = emptyMap()):List<CatalogItem>{
        val p=activeManifest(providerId,Category.CATALOGS)
        val data=requestJson(p,route(p,"catalog",type,id,extra))
        val arr=data.optJSONArray("metas")?:data.optJSONArray("items")?:JSONArray()
        return (0 until arr.length()).mapNotNull{arr.optJSONObject(it)?.let(::normalizeCatalog)}
    }
    fun meta(providerId:String,type:String,id:String):CatalogItem?{
        val p=activeManifest(providerId,Category.METADATA)
        val data=requestJson(p,route(p,"meta",type,id,emptyMap()))
        return (data.optJSONObject("meta")?:data.optJSONArray("metas")?.optJSONObject(0))?.let(::normalizeCatalog)
    }
    /** Neutral domain-facing stream API; the legacy method below remains source-compatible. */
    fun streamsContracts(providerId:String,type:String,id:String):List<AddonStream>{
        val p=activeManifest(providerId,Category.STREAMS)
        val arr=requestJson(p,route(p,"stream",type,id,emptyMap())).optJSONArray("streams")?:JSONArray()
        return (0 until arr.length()).mapNotNull{arr.optJSONObject(it)?.let{obj->normalizeStreamContract(obj,p.name)}}
    }

    /** Compatibility API for existing playback and presentation callers. */
    fun streams(providerId:String,type:String,id:String):List<StreamSource> =
        streamsContracts(providerId,type,id).map { AddonRuntimeMappers.run { it.toExtensionModel() } }

    /**
     * Normalizes a result returned by an explicitly enabled, isolated JavaScript provider.
     * The provider must still be enabled and Safe Mode must remain off at consumption time.
     */
    fun externalStreams(providerId:String, rawJson:String):List<StreamSource>{
        val provider=synchronized(lock){
            providers.firstOrNull{
                it.id==providerId && it.enabled && it.format==Format.JS_QUARANTINED &&
                    Category.STREAMS in it.categories && !safeMode
            }
        }?:return emptyList()
        val array=runCatching{
            val trimmed=rawJson.trim()
            if(trimmed.startsWith("[")) JSONArray(trimmed) else {
                val root=JSONObject(trimmed)
                root.optJSONArray("streams") ?: root.optJSONArray("sources") ?:
                    root.optJSONArray("results") ?: root.optJSONArray("items") ?: root.optJSONArray("data") ?:
                    root.optJSONObject("data")?.let{data->
                        data.optJSONArray("streams") ?: data.optJSONArray("sources") ?: data.optJSONArray("results") ?: data.optJSONArray("items")
                    } ?: JSONArray().also{if(root.has("url")||root.has("externalUrl"))it.put(root)}
            }
        }.getOrDefault(JSONArray())
        return (0 until array.length()).mapNotNull{index->
            when(val item=array.opt(index)){
                is JSONObject -> item
                is String -> JSONObject().put("url",item)
                else -> null
            }
        }.mapNotNull{normalizeStreamContract(it,provider.name)}
            .map{AddonRuntimeMappers.run{it.toExtensionModel()}}
    }
    fun subtitles(providerId:String,type:String,id:String):List<Subtitle>{
        val p=activeManifest(providerId,Category.SUBTITLES)
        val arr=requestJson(p,route(p,"subtitles",type,id,emptyMap())).optJSONArray("subtitles")?:JSONArray()
        return (0 until arr.length()).mapNotNull{arr.optJSONObject(it)?.let{obj->
            obj.optString("url").takeIf{it.isNotBlank()}?.let{url->
                val headers = subtitleRequestHeaders(obj)
                Subtitle(obj.optString("id").ifBlank{null},url,obj.optString("lang").ifBlank{null},
                    obj.optString("label").ifBlank{null},
                    obj.optString("mimeType").ifBlank{obj.optString("mime_type")}.ifBlank{null},headers)
            }
        }}
    }

    /** Ordered fallback: provider #2 is attempted when #1 errors, times out or returns null. */
    fun <T:Any> withFallback(category:Category,call:(Provider)->T?):T?{
        if(safeMode){log("WARN","core","Safe Mode blocked provider requests");return null}
        val candidates=synchronized(lock){providers.filter{it.enabled&&it.format==Format.MANIFEST&&category in it.categories}.sortedBy{it.priority}}
        for(p in candidates){
            try{
                val start=System.nanoTime();val value=call(p);val elapsed=(System.nanoTime()-start)/1_000_000
                setHealth(p.id,if(value==null)Health.OFFLINE else Health.ONLINE,elapsed)
                AddonRuntimeEventBus.publish(AddonRuntimeEvent.ProviderCheckRecorded(p.repositoryUrl?:p.url, value != null, elapsed, if(value==null)"Empty provider response" else ""))
                if(value!=null)return value
            }catch(e:Exception){
                setHealth(p.id,Health.OFFLINE,null)
                AddonRuntimeEventBus.publish(AddonRuntimeEvent.ProviderCheckRecorded(p.repositoryUrl?:p.url, false, null, e.message?:"Provider failed"))
                log("ERROR",p.id,e.message?:"Provider failed")
            }
        }
        return null
    }

    /** Configuration export excludes credentials by default. Secrets must use Android Keystore storage. */
    fun exportBackup():JSONObject=synchronized(lock){
        JSONObject().put("schemaVersion",1).put("safeMode",safeMode)
            .put("providers",JSONArray().apply{
                providers.forEach{p->
                    put(JSONObject().put("id",p.id).put("name",p.name).put("version",p.version)
                        .put("url",p.url).put("format",p.format.name).put("enabled",p.enabled).put("priority",p.priority)
                        .apply{p.repositoryUrl?.let{put("repositoryUrl",it)}}
                        .put("categories",JSONArray().apply{p.categories.forEach{put(it.name)}}))
                }
            })
            .put("apis",JSONArray().apply{
                apis.forEach{slot->
                    put(JSONObject().put("id",slot.id).put("name",slot.name).put("enabled",slot.enabled))
                }
            })
            .put("repositories",JSONArray().apply{
                repositories.forEach{repo->
                    put(JSONObject().put("id",repo.id).put("name",repo.name).put("url",repo.url)
                        .put("version",repo.version).put("packageCount",repo.packageCount).put("updatedAt",repo.updatedAt))
                }
            })
    }
    fun importBackup(json:JSONObject){
        require(json.optInt("schemaVersion")==1){"Unsupported backup version"}
        val restored= mutableListOf<Provider>();val arr=json.optJSONArray("providers")?:JSONArray()
        for(i in 0 until arr.length()){
            val o=arr.optJSONObject(i)?:continue
            val format=runCatching{Format.valueOf(o.optString("format"))}.getOrDefault(Format.PACKAGE_QUARANTINED)
            val ca=o.optJSONArray("categories")?:JSONArray()
            val cats=(0 until ca.length()).mapNotNull{runCatching{Category.valueOf(ca.optString(it))}.getOrNull()}.toSet()
            restored.add(Provider(o.optString("id"),o.optString("name"),o.optString("version"),o.optString("url"),format,cats,
                enabled=o.optBoolean("enabled")&&format==Format.MANIFEST,priority=o.optInt("priority"),
                health=if(format==Format.MANIFEST)Health.UNKNOWN else Health.QUARANTINED,
                repositoryUrl=o.optString("repositoryUrl").ifBlank{null}))
        }
        synchronized(lock){
            providers.clear();restored.sortedBy{it.priority}.forEachIndexed{i,p->providers.add(p.copy(priority=i))}
            val apiArr=json.optJSONArray("apis")?:JSONArray()
            for(i in 0 until apiArr.length()){val a=apiArr.optJSONObject(i)?:continue;val n=apis.indexOfFirst{it.id==a.optString("id")}
                if(n>=0)apis[n]=apis[n].copy(enabled=a.optBoolean("enabled",true))}
            repositories.clear()
            val repoArr=json.optJSONArray("repositories")?:JSONArray()
            for(i in 0 until repoArr.length()){
                val r=repoArr.optJSONObject(i)?:continue
                repositories.add(Repository(r.optString("id"),r.optString("name"),r.optString("url"),
                    r.optString("version","unknown"),r.optInt("packageCount"),r.optLong("updatedAt")))
            }
        }
        setSafeMode(json.optBoolean("safeMode",true));log("INFO","backup","Configuration restored")
    }

    private fun activeManifest(id:String,category:Category):Provider{
        check(!safeMode){"Safe Mode is enabled"}
        return synchronized(lock){providers.firstOrNull{it.id==id&&it.enabled&&it.format==Format.MANIFEST&&category in it.categories}
            ?:throw IllegalStateException("Provider disabled or unsupported category")}
    }
    private fun route(p:Provider,resource:String,type:String,id:String?,extra:Map<String,String>):String{
        val root=p.url.substringBeforeLast('/').trimEnd('/')
        return buildString{append(root).append('/').append(resource).append('/').append(enc(type))
            if(!id.isNullOrBlank())append('/').append(enc(id))
            if(extra.isNotEmpty())append('.').append(extra.entries.joinToString("."){enc(it.key)+"="+enc(it.value)})
            append(".json")}
    }
    private fun requestJson(p:Provider,url:String):JSONObject{
        val start=System.nanoTime()
        return try{fetchJson(url).also{setHealth(p.id,Health.ONLINE,(System.nanoTime()-start)/1_000_000)}}
        catch(e:Exception){setHealth(p.id,Health.OFFLINE,null);log("ERROR",p.id,e.message?:"Request failed");throw e}
    }
    private fun validateRemoteUrl(address:String):URL =
        RemoteHttpPolicy.validatePublicHttpUrl(
            address,
            RemoteHttpPolicy.ValidationMessages(
                scheme = "Only HTTP(S) extension URLs are accepted",
                credentials = "URLs containing embedded credentials are not accepted",
                missingHost = "URL host is missing",
                localHost = "Local hosts are not allowed",
                privateAddress = "Private or local network addresses are not allowed"
            )
        )

    private fun fetchJson(address:String):JSONObject {
        val response = RemoteHttpPolicy.getText(
            address,
            RemoteHttpPolicy.RequestOptions(
                connectTimeoutMs = REQUEST_TIMEOUT_MS,
                readTimeoutMs = REQUEST_TIMEOUT_MS,
                headers = mapOf(
                    "Accept" to "application/json",
                    "User-Agent" to "SMflix-ProviderEngine/1.0"
                ),
                readErrorBody = true,
                emptyBodyMessage = "Empty HTTP response",
                redirectLimitMessage = "Too many provider redirects",
                missingLocationMessage = "Redirect missing Location",
                responseTooLargeMessage = "Provider response exceeds 2MB"
            ),
            RemoteHttpPolicy.ValidationMessages(
                scheme = "Only HTTP(S) extension URLs are accepted",
                credentials = "URLs containing embedded credentials are not accepted",
                missingHost = "URL host is missing",
                localHost = "Local hosts are not allowed",
                privateAddress = "Private or local network addresses are not allowed"
            )
        )
        if (response.statusCode !in 200..299) throw IllegalStateException("HTTP ${response.statusCode}")
        val text = response.body
        return if (text.trimStart().startsWith("[")) JSONObject().put("plugins", JSONArray(text))
        else JSONObject(text)
    }
    private fun normalizeCatalog(o:JSONObject)=CatalogItem(o.optString("id").ifBlank{o.optString("imdb_id")},
        o.optString("name").ifBlank{o.optString("title")},o.optString("poster").ifBlank{o.optString("poster_path")}.ifBlank{null},
        o.optString("type").ifBlank{o.optString("media_type")}.ifBlank{null},o.optString("year").take(4).toIntOrNull(),
        if(o.has("imdbRating"))o.optString("imdbRating").toDoubleOrNull() else o.optDouble("rating").takeIf{it>0},
        when(val g=o.opt("genre")){is JSONArray->(0 until g.length()).map{g.optString(it)};is String->g.split(",").map{it.trim()}.filter{it.isNotEmpty()};else->emptyList()})
    private fun subtitleRequestHeaders(subtitle: JSONObject): Map<String,String> {
        val headers = linkedMapOf<String,String>()
        subtitle.optJSONObject("headers")?.let { source ->
            source.keys().forEach { key -> headers[key] = source.optString(key) }
        }
        subtitle.optJSONObject("requestHeaders")?.let { source ->
            source.keys().forEach { key -> headers[key] = source.optString(key) }
        }
        subtitle.optJSONObject("behaviorHints")?.optJSONObject("proxyHeaders")?.optJSONObject("request")?.let { source ->
            source.keys().forEach { key -> headers[key] = source.optString(key) }
        }
        return headers
    }

    internal fun repositoryEntryCategories(entry:JSONObject):Set<Category>{
        val section=entry.optString("_smflixRepositorySection").lowercase()
        if(section=="providers"||section=="scrapers") return setOf(Category.STREAMS)
        val values=mutableSetOf<Category>()
        listOf("capabilities","categories","resources","supportedResources").forEach{key->
            val array=entry.optJSONArray(key)?:return@forEach
            for(i in 0 until array.length()){
                val value=array.opt(i)
                val name=if(value is JSONObject)value.optString("name") else value?.toString().orEmpty()
                when(name.lowercase()){
                    "stream","streams"->values.add(Category.STREAMS)
                    "catalog","catalogs"->values.add(Category.CATALOGS)
                    "meta","metadata"->values.add(Category.METADATA)
                    "subtitle","subtitles"->values.add(Category.SUBTITLES)
                }
            }
        }
        return values.ifEmpty{setOf(Category.OTHER)}
    }

    private fun normalizeStreamContract(o:JSONObject,provider:String):AddonStream?{
        val url=o.optString("url").ifBlank{o.optString("externalUrl")};if(url.isBlank()||runCatching{validateRemoteUrl(url)}.isFailure)return null
        val subs=o.optJSONArray("subtitles")?:JSONArray()
        val subtitles=(0 until subs.length()).mapNotNull{subs.optJSONObject(it)?.let{s->
            s.optString("url").takeIf{it.isNotBlank()}?.takeIf{runCatching{validateRemoteUrl(it)}.isSuccess}?.let{url->
                AddonSubtitle(s.optString("id").ifBlank{null},url,s.optString("lang").ifBlank{null},
                    s.optString("label").ifBlank{null},
                    s.optString("mimeType").ifBlank{s.optString("mime_type")}.ifBlank{null},
                    subtitleRequestHeaders(s))
            }
        }}
        val headers= mutableMapOf<String,String>()
        o.optJSONObject("headers")?.let{h->h.keys().forEach{headers[it]=h.optString(it)}}
        o.optJSONObject("behaviorHints")?.optJSONObject("proxyHeaders")?.optJSONObject("request")?.let{h->h.keys().forEach{headers[it]=h.optString(it)}}
        val streamPath = url.substringBefore('?').lowercase()
        val streamType = when {
            streamPath.endsWith(".mpd") -> "DASH"
            streamPath.endsWith(".m3u8") -> "HLS"
            else -> "MP4"
        }
        return AddonStream(o.optString("name").ifBlank{provider},o.optString("title").ifBlank{provider},url,
            o.optString("quality").ifBlank{null},streamType,headers,subtitles)
    }
    private fun setHealth(id:String,health:Health,latency:Long?)=synchronized(lock){
        val i=providers.indexOfFirst{it.id==id}
        if(i>=0){
            val failures=if(health==Health.OFFLINE) (consecutiveFailures[id]?:0)+1 else 0
            consecutiveFailures[id]=failures
            lastCheckedAt[id]=System.currentTimeMillis()
            when(health){
                Health.ONLINE -> successfulChecks[id]=(successfulChecks[id]?:0)+1
                Health.OFFLINE -> failedChecks[id]=(failedChecks[id]?:0)+1
                else -> Unit
            }
            providers[i]=providers[i].copy(
                enabled=if(failures>=5)false else providers[i].enabled,
                health=if(failures>=5)Health.PAUSED else health,
                latencyMs=latency
            )
            if(failures>=5) log("WARN",id,"Provider auto-paused after 5 consecutive failures")
        }
    }
    private fun compareVersions(a:String,b:String):Int{
        val x=a.trimStart('v').split('.').map{it.toIntOrNull()?:0};val y=b.trimStart('v').split('.').map{it.toIntOrNull()?:0}
        for(i in 0 until maxOf(x.size,y.size)){val d=(x.getOrNull(i)?:0).compareTo(y.getOrNull(i)?:0);if(d!=0)return d};return 0
    }
    private fun enc(v:String)=URLEncoder.encode(v,"UTF-8")
    private fun log(level:String,source:String,message:String){logs.add(Log(System.currentTimeMillis(),level,source,message.take(500)));while(logs.size>300)logs.removeAt(0)}
}
