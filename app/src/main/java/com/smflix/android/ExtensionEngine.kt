package com.smflix.android

import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.net.URLEncoder
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Unified data-only extension engine. Remote JS/ZIP/CS3 content is quarantined and NEVER
 * executed in the app process. A future reviewed capability sandbox may support execution.
 */
object ExtensionEngine {
    const val REQUEST_TIMEOUT_MS = 6_000

    // One shared broker keeps provider-engine quotas global across all manifest/repository requests.
    @Volatile private var providerHttpTransport: SandboxHttpTransport = SandboxHttpBroker()

    /** Internal injection point for deterministic transport tests; null restores the production broker. */
    internal fun setProviderHttpTransportForTests(transport: SandboxHttpTransport?) {
        providerHttpTransport = transport ?: SandboxHttpBroker()
    }

    enum class Format { MANIFEST, REPOSITORY, JS_QUARANTINED, PACKAGE_QUARANTINED }
    enum class Category { STREAMS, CATALOGS, SUBTITLES, METADATA, OTHER }
    enum class Health { UNKNOWN, ONLINE, OFFLINE, PAUSED, QUARANTINED }

    data class CatalogItem(val id:String, val title:String, val poster:String?=null, val type:String?=null,
        val year:Int?=null, val rating:Double?=null, val genre:List<String> = emptyList(),
        val description:String?=null, val background:String?=null)
    data class Subtitle(val id:String?=null, val url:String, val lang:String?=null, val label:String?=null)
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
    @Volatile private var safeMode=false

    fun state()=synchronized(lock){ State(providers.sortedBy{it.priority},apis.toList(),safeMode,logs.toList(),repositories.toList()) }
    fun setSafeMode(value:Boolean){ safeMode=value; log("INFO","core",if(value)"Safe Mode: external providers paused" else "Safe Mode disabled") }
    fun setApiKey(id:String,key:String)=synchronized(lock){ val i=apis.indexOfFirst{it.id==id}; if(i>=0) apis[i]=apis[i].copy(key=key.trim()) }
    fun setApiEnabled(id:String,value:Boolean)=synchronized(lock){ val i=apis.indexOfFirst{it.id==id}; if(i>=0) apis[i]=apis[i].copy(enabled=value) }
    internal fun isUserEnableable(format:Format):Boolean = format==Format.MANIFEST || format==Format.JS_QUARANTINED
    fun setProviderEnabled(id:String,value:Boolean)=synchronized(lock){
        val i=providers.indexOfFirst{it.id==id}
        if(i>=0) {
            val provider=providers[i]
            if(value && !isUserEnableable(provider.format)) {
                providers[i]=provider.copy(enabled=false,health=Health.QUARANTINED)
                log("WARN",id,"Unsupported package provider cannot be enabled; JavaScript providers require the isolated QuickJS runtime")
                return@synchronized
            }
            providers[i]=provider.copy(enabled=value,health=if(value)Health.UNKNOWN else Health.PAUSED)
        }
    }
    fun setProvidersEnabledByUrl(url:String,value:Boolean):Int=synchronized(lock){
        val matching=providers.indices.filter{providers[it].url==url || providers[it].repositoryUrl==url}
        val affected=matching.filter{i->!value || isUserEnableable(providers[i].format)}
        affected.forEach{i->
            val canEnable=isUserEnableable(providers[i].format)
            providers[i]=providers[i].copy(enabled=value && canEnable,
                health=if(!value)Health.PAUSED else if(canEnable)Health.UNKNOWN else Health.QUARANTINED)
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
            UniversalProviderEngine.record(url,false,null,reason)
            throw IllegalStateException(reason,e)
        }
    }

    /** Infer capabilities from Stremio resources, capability lists and explicit stream endpoints. */
    internal fun inferCategories(metadata:JSONObject):Set<Category> {
        val result=linkedSetOf<Category>()
        fun addName(raw:String) {
            val token=raw.trim().lowercase().replace(Regex("[^a-z]"),"")
            when {
                token.contains("stream") -> result.add(Category.STREAMS)
                token.startsWith("catalog") -> result.add(Category.CATALOGS)
                token=="meta" || token.startsWith("metadata") -> result.add(Category.METADATA)
                token.contains("subtitle") -> result.add(Category.SUBTITLES)
            }
        }
        fun visitResource(value:Any?) {
            when(value) {
                is String -> addName(value)
                is JSONArray -> for(i in 0 until value.length()) visitResource(value.opt(i))
                is JSONObject -> {
                    listOf("name","id","type","resource","endpoint","path").forEach { key ->
                        value.opt(key)?.takeIf { it !is JSONObject && it !is JSONArray }?.toString()?.let(::addName)
                    }
                    val keys=value.keys()
                    while(keys.hasNext()) {
                        val key=keys.next()
                        if(key.lowercase().contains("stream") && value.opt(key)!=null) addName(key)
                    }
                }
            }
        }
        visitResource(metadata.opt("resources"))
        visitResource(metadata.opt("capabilities"))
        visitResource(metadata.opt("categories"))
        visitResource(metadata.opt("endpoints"))
        visitResource(metadata.opt("routes"))
        val catalogs=metadata.optJSONArray("catalogs")
        if(catalogs!=null && catalogs.length()>0) result.add(Category.CATALOGS)
        val keys=metadata.keys()
        while(keys.hasNext()) {
            val key=keys.next()
            if(key.lowercase().contains("stream")) {
                val value=metadata.opt(key)
                val valid=when(value) {
                    is String -> value.isNotBlank()
                    is JSONObject -> value.length()>0
                    is JSONArray -> value.length()>0
                    else -> false
                }
                if(valid) result.add(Category.STREAMS)
            }
        }
        return result
    }

    /**
     * Static code-hosted manifest files describe capabilities but do not implement Stremio HTTP routes.
     * Keep this host/path check narrow so ordinary hosted Stremio backends remain eligible.
     */
    internal fun isStaticManifestUrl(url:String):Boolean {
        val parsed=runCatching { URL(url) }.getOrNull() ?: return false
        val host=parsed.host.lowercase().removePrefix("www.")
        val path=parsed.path.lowercase()
        return host=="raw.githubusercontent.com" ||
            host=="gist.githubusercontent.com" ||
            host=="raw.gitlabusercontent.com" ||
            host=="github.io" || host.endsWith(".github.io") ||
            (host=="cdn.jsdelivr.net" && path.startsWith("/gh/")) ||
            (host=="gitlab.com" && path.contains("/-/raw/")) ||
            (host=="bitbucket.org" && path.contains("/raw/")) ||
            (host=="codeberg.org" && path.contains("/src/branch/")) ||
            (host=="github.com" && (path.contains("/blob/") || path.contains("/raw/")))
    }

    internal fun isStaticManifestProvider(provider:Provider):Boolean =
        provider.format==Format.MANIFEST && isStaticManifestUrl(provider.url)

    /** URL and payload-aware Stremio manifest detection shared by install and refresh. */
    internal fun isManifestPayload(url:String,json:JSONObject):Boolean {
        val path=runCatching{URL(url).path.lowercase()}.getOrDefault(url.substringBefore('?').lowercase())
        // Use opt(...).toString().orEmpty() instead of optString(...): Android's
        // local JVM android.jar stubs may return null from optString in unit tests.
        val hasId = json.opt("id")?.toString().orEmpty().isNotBlank()
        // JSONObject.optJSONArray() can be a null-returning Android local-JVM stub.
        // Read the raw value through opt() and verify the JSON array type instead.
        val hasResources = json.opt("resources") is JSONArray || json.opt("resources") is JSONObject
        val hasCatalogs = json.opt("catalogs") is JSONArray
        val hasStreamEndpoint = Category.STREAMS in inferCategories(json)
        val hasTypes = json.opt("types") is JSONArray
        val hasVersion = json.opt("version")?.toString().orEmpty().isNotBlank()
        return path.endsWith("/manifest.json") ||
            (hasId && (hasResources || hasCatalogs || hasStreamEndpoint)) ||
            (hasId && hasResources && hasVersion && hasTypes)
    }

    private fun installManifest(url:String,json:JSONObject,repositoryUrl:String?=null):Provider{
        val id=json.optString("id").ifBlank{"manifest_"+url.hashCode().toUInt().toString(16)}
        val cats=inferCategories(json).ifEmpty{setOf(Category.OTHER)}
        val p=Provider(id,json.optString("name",id),json.optString("version","0.0.0"),url,Format.MANIFEST,cats,manifest=json,repositoryUrl=repositoryUrl)
        synchronized(lock){providers.removeAll{it.id==id};providers.add(p.copy(priority=providers.size))}
        log("INFO",id,"Manifest installed, version "+p.version); return p
    }

    /** Returns the first supported repository entry array, including common nested data wrappers. */
    internal fun repositoryEntries(json:JSONObject):JSONArray {
        val data=json.optJSONObject("data")
        return json.optJSONArray("plugins")?:json.optJSONArray("providers")?:json.optJSONArray("addons")?:
            json.optJSONArray("extensions")?:json.optJSONArray("items")?:json.optJSONArray("sources")?:json.optJSONArray("packages")?:
            data?.optJSONArray("plugins")?:data?.optJSONArray("providers")?:data?.optJSONArray("addons")?:
            data?.optJSONArray("extensions")?:data?.optJSONArray("items")?:data?.optJSONArray("sources")?:
            data?.optJSONArray("packages")?:JSONArray()
    }

    private fun installRepository(url:String,json:JSONObject):List<Provider>{
        val list=repositoryEntries(json)
        require(list.length()>0) {
            "Repository JSON has no provider entries. Expected plugins, providers, addons, extensions, items, sources or packages array."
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
            val child=entry.optString("url").ifBlank{entry.optString("manifestUrl")}
                .ifBlank{entry.optJSONObject("manifest")?.optString("url").orEmpty()}
                .ifBlank{entry.optString("manifest")}
                .ifBlank{entry.optString("file")}.ifBlank{entry.optString("download")}
                .ifBlank{entry.optString("link")}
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
                if(!seenIds.add(id)) {
                    failed++
                    log("WARN",url,"Duplicate repository provider ID '$id' at entry #${i+1}; duplicate skipped")
                    continue
                }
                val lower=resolved.substringBefore('?').lowercase()
                val candidate:Provider = when {
                    lower.endsWith(".js")||lower.endsWith(".mjs") -> {
                        val previous=synchronized(lock){providers.firstOrNull{it.id==id}}
                        val categories=inferCategories(entry).ifEmpty{setOf(Category.STREAMS)}
                        Provider(id,entry.optString("name",id),entry.optString("version","unknown"),resolved,
                            Format.JS_QUARANTINED,categories,enabled=previous?.enabled?:false,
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
                                    categories=aperture.categories,
                                    enabled=previous?.enabled?:false,
                                    health=if(previous?.enabled==true)Health.UNKNOWN else Health.QUARANTINED,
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
                                    enabled=previous?.enabled?:false,health=if(previous?.enabled==true)Health.UNKNOWN else Health.PAUSED)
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
                log(if(candidate.format==Format.MANIFEST)"INFO" else "WARN",id,
                    when {
                        candidate.format==Format.MANIFEST -> "Repository provider installed: ${candidate.name} v${candidate.version}"
                        isAperture -> "Aperture metadata indexed; provider JavaScript remains quarantined: ${candidate.name}"
                        else -> "Repository package quarantined (unsupported executable/package format): ${candidate.name}"
                    })
            } catch(e:Exception) {
                failed++
                val reason=technicalReason(e)
                log("ERROR",url,"Repository entry #${i+1} (${entry.optString("name").ifBlank{child}}) failed: $reason")
                UniversalProviderEngine.record(url,false,null,reason)
            }
        }
        // A partial refresh must not delete previously indexed providers whose entries failed.
        // Prune stale children only after every entry was processed successfully.
        if(failed==0) synchronized(lock){providers.removeAll{it.repositoryUrl==url && it.id !in seenIds}}
        val repositoryId=json.optString("id").ifBlank{"repository_"+url.hashCode().toUInt().toString(16)}
        val repository=Repository(repositoryId,json.optString("name").ifBlank{url.substringAfterLast('/')},
            url,json.optString("version","unknown"),list.length(),System.currentTimeMillis())
        synchronized(lock){repositories.removeAll{it.url==url};repositories.add(repository)}
        val manifestCount=added.count{it.format==Format.MANIFEST}
        val apertureCount=added.count{it.format==Format.JS_QUARANTINED&&it.repoEntry?.optString("ecosystem").equals("aperture",true)}
        log(if(failed>0)"WARN" else "INFO",url,
            "Repository indexed: ${list.length()} entries, $manifestCount declarative providers, $apertureCount Aperture metadata entries, $failed failed; executable packages remain quarantined")
        return added
    }

    /** Adds the exact technical failure to the local diagnostics log without exposing credentials. */
    fun recordFailure(source:String,error:Throwable) {
        val reason=technicalReason(error)
        log("ERROR",source,reason)
        UniversalProviderEngine.record(source,false,null,reason)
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
        val categories=if(format==Format.JS_QUARANTINED)setOf(Category.STREAMS) else setOf(Category.OTHER)
        val p=Provider("quarantine_"+url.hashCode().toUInt().toString(16),url.substringAfterLast('/'),"unknown",
            url,format,categories,enabled=false,health=Health.QUARANTINED)
        synchronized(lock){providers.removeAll{it.id==p.id};providers.add(p.copy(priority=providers.size))}
        log("WARN",p.id,"Imported to quarantine; external code is not executed")
        return p
    }

    fun catalog(providerId:String,type:String,id:String?=null,extra:Map<String,String> = emptyMap()):List<CatalogItem>{
        val p=activeManifest(providerId,Category.CATALOGS,"catalog",type,id)
        check(!isStaticManifestUrl(p.url)) { "Static manifest files do not provide live /catalog endpoints; use the companion isolated JavaScript provider." }
        val filters=validateCatalogExtras(p,id,type,extra)
        val data=requestJson(p,route(p,"catalog",type,id,filters))
        val arr=data.optJSONArray("metas")?:data.optJSONArray("items")?:JSONArray()
        return (0 until arr.length()).mapNotNull{arr.optJSONObject(it)?.let(::normalizeCatalog)}
    }
    fun meta(providerId:String,type:String,id:String):CatalogItem?{
        val p=activeManifest(providerId,Category.METADATA,"meta",type,id)
        val data=requestJson(p,route(p,"meta",type,id,emptyMap()))
        return (data.optJSONObject("meta")?:data.optJSONArray("metas")?.optJSONObject(0))?.let(::normalizeCatalog)
    }
    fun streams(providerId:String,type:String,id:String):List<StreamSource>{
        val p=activeManifest(providerId,Category.STREAMS,"stream",type,id)
        check(!isStaticManifestUrl(p.url)) { "Static manifest files do not provide live /stream endpoints; use the companion isolated JavaScript provider." }
        val arr=requestJson(p,route(p,"stream",type,id,emptyMap())).optJSONArray("streams")?:JSONArray()
        return (0 until arr.length()).mapNotNull{arr.optJSONObject(it)?.let{obj->normalizeStream(obj,p.name)}}
    }
    fun subtitles(providerId:String,type:String,id:String):List<Subtitle>{
        val p=activeManifest(providerId,Category.SUBTITLES,"subtitles",type,id)
        val arr=requestJson(p,route(p,"subtitles",type,id,emptyMap())).optJSONArray("subtitles")?:JSONArray()
        return (0 until arr.length()).mapNotNull{arr.optJSONObject(it)?.let{obj->
            obj.optString("url").takeIf{it.isNotBlank()}?.let{Subtitle(obj.optString("id").ifBlank{null},it,obj.optString("lang").ifBlank{null},obj.optString("label").ifBlank{null})}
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
                UniversalProviderEngine.record(p.repositoryUrl?:p.url,value!=null,elapsed,if(value==null)"Empty provider response" else "")
                if(value!=null)return value
            }catch(e:Exception){
                setHealth(p.id,Health.OFFLINE,null)
                UniversalProviderEngine.record(p.repositoryUrl?:p.url,false,null,e.message?:"Provider failed")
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
            val effectiveCategories=if(format==Format.JS_QUARANTINED && cats.all{it==Category.OTHER}) setOf(Category.STREAMS) else cats
            restored.add(Provider(o.optString("id"),o.optString("name"),o.optString("version"),o.optString("url"),format,effectiveCategories,
                enabled=o.optBoolean("enabled")&&isUserEnableable(format),priority=o.optInt("priority"),
                health=if(isUserEnableable(format))Health.UNKNOWN else Health.QUARANTINED,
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

    private fun activeManifest(id:String,category:Category,resource:String,type:String,contentId:String?=null):Provider{
        check(!safeMode){"Safe Mode is enabled"}
        val provider=synchronized(lock){providers.firstOrNull{it.id==id&&it.enabled&&it.format==Format.MANIFEST&&category in it.categories}
            ?:throw IllegalStateException("Provider disabled or unsupported category")}
        check(manifestSupportsResource(provider,resource,type,contentId)) {
            "Manifest provider does not declare $resource for type=$type id=" + contentId.orEmpty()
        }
        return provider
    }

    /** Apply Stremio resource-level types/idPrefixes before any endpoint is queried. */
    private fun manifestSupportsResource(p:Provider,resource:String,type:String,id:String?):Boolean {
        val manifest=p.manifest ?: return true
        val globalTypes=manifest.optJSONArray("types")
        if(globalTypes!=null && globalTypes.length()>0 && (0 until globalTypes.length()).none { globalTypes.optString(it).equals(type,true) }) return false
        val globalPrefixes=manifest.optJSONArray("idPrefixes")
        if(globalPrefixes!=null && globalPrefixes.length()>0 && !id.isNullOrBlank() && (0 until globalPrefixes.length()).none { id.startsWith(globalPrefixes.optString(it)) }) return false
        val resources=manifest.optJSONArray("resources") ?: return true
        if(resources.length()==0) return true
        return (0 until resources.length()).any { index ->
            val item=resources.opt(index)
            val name=if(item is JSONObject) item.optString("name") else item?.toString().orEmpty()
            if(!name.equals(resource,true)) false else if(item !is JSONObject) true else {
                val types=item.optJSONArray("types")
                val prefixes=item.optJSONArray("idPrefixes")
                (types==null || types.length()==0 || (0 until types.length()).any { types.optString(it).equals(type,true) }) &&
                    (prefixes==null || prefixes.length()==0 || id.isNullOrBlank() || (0 until prefixes.length()).any { id.startsWith(prefixes.optString(it)) })
            }
        }
    }

    /** Only declared catalog extra properties are forwarded; option lists are enforced. */
    private fun validateCatalogExtras(p:Provider,catalogId:String?,type:String,extra:Map<String,String>):Map<String,String> {
        if(extra.isEmpty()) return emptyMap()
        val catalogs=p.manifest?.optJSONArray("catalogs")
            ?: throw IllegalArgumentException("Manifest does not declare catalog extra filters")
        val candidates=(0 until catalogs.length()).mapNotNull { catalogs.optJSONObject(it) }
            .filter { it.optString("type").equals(type,true) && (catalogId.isNullOrBlank() || it.optString("id")==catalogId) }
        val catalog=candidates.firstOrNull { candidate ->
            val properties=candidate.optJSONArray("extra") ?: JSONArray()
            extra.keys.all { key -> (0 until properties.length()).any { properties.optJSONObject(it)?.optString("name")==key } }
        } ?: throw IllegalArgumentException("Catalog does not declare the requested filters")
        val properties=catalog.optJSONArray("extra") ?: JSONArray()
        val accepted=linkedMapOf<String,String>()
        for((key,value) in extra) {
            val property=(0 until properties.length()).mapNotNull { properties.optJSONObject(it) }
                .firstOrNull { it.optString("name")==key }
                ?: throw IllegalArgumentException("Undeclared catalog filter: $key")
            val options=property.optJSONArray("options")
            if(options!=null && options.length()>0) require((0 until options.length()).any { options.optString(it)==value }) {
                "Unsupported value for catalog filter: $key"
            }
            accepted[key]=value
        }
        return accepted
    }
    private fun route(p:Provider,resource:String,type:String,id:String?,extra:Map<String,String>):String{
        val root=p.url.substringBeforeLast('/').trimEnd('/')
        return buildString{append(root).append('/').append(resource).append('/').append(enc(type))
            if(!id.isNullOrBlank())append('/').append(enc(id))
            if(extra.isNotEmpty())append('/').append(extra.entries.joinToString("&"){enc(it.key)+"="+enc(it.value)})
            append(".json")}
    }
    private fun requestJson(p:Provider,url:String):JSONObject{
        val start=System.nanoTime()
        return try{fetchJson(url).also{setHealth(p.id,Health.ONLINE,(System.nanoTime()-start)/1_000_000)}}
        catch(e:Exception){setHealth(p.id,Health.OFFLINE,null);log("ERROR",p.id,e.message?:"Request failed");throw e}
    }
    private fun validateRemoteUrl(address:String):URL{
        val parsed=URL(address)
        require(parsed.protocol.equals("https",true)||parsed.protocol.equals("http",true)){"Only HTTP(S) extension URLs are accepted"}
        require(parsed.userInfo==null){"URLs containing embedded credentials are not accepted"}
        require(parsed.host.isNotBlank()){"URL host is missing"}
        val host=parsed.host.lowercase()
        require(host !in setOf("localhost","localhost.localdomain")){"Local hosts are not allowed"}
        val resolved=InetAddress.getAllByName(parsed.host)
        require(resolved.isNotEmpty() && resolved.all { ip ->
            !ip.isAnyLocalAddress && !ip.isLoopbackAddress && !ip.isLinkLocalAddress &&
                !ip.isSiteLocalAddress && !ip.isMulticastAddress
        }){"Private or local network addresses are not allowed"}
        return parsed
    }

    /**
     * All provider metadata/index requests go through the same host-owned transport used by
     * the sandbox bridge. The broker pins DNS per hop, validates redirects, enforces HTTPS,
     * applies per-engine quotas, and caps response bytes before JSON parsing.
     */
    /**
     * Shared bounded text fetch for provider metadata and URL inspection.
     * Only the host-owned broker performs network I/O; callers cannot select quota identity.
     */
    internal fun fetchText(address:String, acceptHeader:String = "application/json"):String {
        val target = SandboxHttpPolicy.validateTarget(address)
        val response = providerHttpTransport.execute(
            request = SandboxHttpRequestPolicy.Request(
                url = target.url,
                headers = mapOf("accept" to acceptHeader)
            ),
            pluginId = "smflix-provider-engine",
            cancellationSignal = null
        )
        if (response.statusCode !in 200..299) {
            throw IllegalStateException("HTTP ${response.statusCode}")
        }
        return response.body.toString(Charsets.UTF_8)
    }

    internal fun fetchJson(address:String):JSONObject {
        val text = fetchText(address)
        return if (text.trimStart().startsWith("[")) {
            JSONObject().put("plugins", JSONArray(text))
        } else {
            JSONObject(text)
        }
    }
    internal fun normalizeCatalog(o:JSONObject)=CatalogItem(o.optString("id").ifBlank{o.optString("imdb_id")},
        o.optString("name").ifBlank{o.optString("title")},o.optString("poster").ifBlank{o.optString("poster_path")}.ifBlank{null},
        o.optString("type").ifBlank{o.optString("media_type")}.ifBlank{null},o.optString("year").take(4).toIntOrNull(),
        if(o.has("imdbRating"))o.optString("imdbRating").toDoubleOrNull() else o.optDouble("rating").takeIf{it>0},
        when(val g=o.opt("genre")){is JSONArray->(0 until g.length()).map{g.optString(it)};is String->g.split(",").map{it.trim()}.filter{it.isNotEmpty()};else->emptyList()},
        o.optString("description").ifBlank{o.optString("overview")}.ifBlank{null},
        o.optString("background").ifBlank{o.optString("fanart")}.ifBlank{o.optString("backdrop")}.ifBlank{null})
    private fun normalizeStream(o:JSONObject,provider:String):StreamSource?{
        val url=o.optString("url").ifBlank{o.optString("externalUrl")};if(url.isBlank()||runCatching{validateRemoteUrl(url)}.isFailure)return null
        val subs=o.optJSONArray("subtitles")?:JSONArray()
        val subtitles=(0 until subs.length()).mapNotNull{subs.optJSONObject(it)?.let{s->s.optString("url").takeIf{it.isNotBlank()}?.takeIf{runCatching{validateRemoteUrl(it)}.isSuccess}?.let{Subtitle(s.optString("id").ifBlank{null},it,s.optString("lang").ifBlank{null},s.optString("label").ifBlank{null})}}}
        val headers= linkedMapOf<String,String>()
        fun mergeRequestHeaders(source:JSONObject?) {
            source ?: return
            val keys=source.keys()
            while(keys.hasNext()) {
                val key=keys.next()
                val previous=headers.keys.firstOrNull { it.equals(key,true) }
                if(previous!=null) headers.remove(previous)
                val value=source.optString(key)
                if(value.isNotBlank()) headers[key]=value
            }
        }
        mergeRequestHeaders(o.optJSONObject("headers"))
        mergeRequestHeaders(o.optJSONObject("behaviorHints")?.optJSONObject("proxyHeaders")?.optJSONObject("request"))
        val streamPath = url.substringBefore('?').lowercase()
        val streamType = when {
            streamPath.endsWith(".mpd") -> "DASH"
            streamPath.endsWith(".m3u8") -> "HLS"
            else -> "MP4"
        }
        return StreamSource(o.optString("name").ifBlank{provider},o.optString("title").ifBlank{provider},url,
            o.optString("quality").ifBlank{null},streamType,headers,subtitles)
    }
    private fun setHealth(id:String,health:Health,latency:Long?)=synchronized(lock){
        val i=providers.indexOfFirst{it.id==id}
        if(i>=0){
            val failures=if(health==Health.OFFLINE) (consecutiveFailures[id]?:0)+1 else 0
            consecutiveFailures[id]=failures
            providers[i]=providers[i].copy(
                enabled=if(failures>=5)false else providers[i].enabled,
                health=if(failures>=5)Health.PAUSED else health,
                latencyMs=latency
            )
            if(failures>=5) log("WARN",id,"Provider auto-paused after 5 consecutive failures")
        }
    }
    /** Semantic version ordering, including prerelease identifiers and large numeric components. */
    internal fun compareVersions(a:String,b:String):Int {
        fun parse(raw:String):Triple<List<String>,List<String>?,String> {
            val normalized=raw.trim().removePrefix("v").removePrefix("V")
            val withoutBuild=normalized.substringBefore('+')
            val core=withoutBuild.substringBefore('-')
            val prerelease=withoutBuild.substringAfter('-', "").takeIf { '-' in withoutBuild }
            return Triple(core.split('.'), prerelease?.split('.'), normalized)
        }
        fun compareNumeric(left:String,right:String):Int {
            val l=left.trimStart('0').ifEmpty { "0" }
            val r=right.trimStart('0').ifEmpty { "0" }
            return l.length.compareTo(r.length).takeIf { it!=0 } ?: l.compareTo(r)
        }
        val left=parse(a)
        val right=parse(b)
        val leftValid=left.first.isNotEmpty() && left.first.all { it.isNotEmpty() && it.all(Char::isDigit) }
        val rightValid=right.first.isNotEmpty() && right.first.all { it.isNotEmpty() && it.all(Char::isDigit) }
        if(leftValid && !rightValid) return 1
        if(!leftValid && rightValid) return -1
        if(!leftValid && !rightValid) return left.third.compareTo(right.third, ignoreCase=true)
        for(index in 0 until maxOf(left.first.size,right.first.size)) {
            val l=left.first.getOrNull(index) ?: "0"
            val r=right.first.getOrNull(index) ?: "0"
            val compared=compareNumeric(l,r)
            if(compared!=0) return compared
        }
        val lPre=left.second
        val rPre=right.second
        if(lPre==null && rPre==null) return 0
        if(lPre==null) return 1
        if(rPre==null) return -1
        for(index in 0 until minOf(lPre.size,rPre.size)) {
            val l=lPre[index]
            val r=rPre[index]
            val lNumeric=l.isNotEmpty() && l.all(Char::isDigit)
            val rNumeric=r.isNotEmpty() && r.all(Char::isDigit)
            val compared=when {
                lNumeric && rNumeric -> compareNumeric(l,r)
                lNumeric -> -1
                rNumeric -> 1
                else -> l.compareTo(r,ignoreCase=true)
            }
            if(compared!=0) return compared
        }
        return lPre.size.compareTo(rPre.size)
    }
    private fun enc(v:String)=URLEncoder.encode(v,"UTF-8")
    private fun log(level:String,source:String,message:String){logs.add(Log(System.currentTimeMillis(),level,source,message.take(500)));while(logs.size>300)logs.removeAt(0)}
}
