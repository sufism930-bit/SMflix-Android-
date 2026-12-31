package com.smflix.android

import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.net.URLEncoder
import java.net.InetAddress

/**
 * Data-only universal resolver. Remote executable modules are deliberately quarantined:
 * only declarative JSON/manifests and direct media URLs are accepted.
 */
object UniversalProviderEngine {
    enum class Kind { MANIFEST, REPOSITORY, PLAYLIST, DIRECT_MEDIA, REST_JSON, QUARANTINED }
    enum class Status { ONLINE, SLOW, ERROR, PAUSED, UNKNOWN }
    data class Detection(val kind: Kind, val elapsedMs: Long, val sampleCount: Int, val raw: String,
        val title: String, val capabilities: Set<String>, val endpoints: List<String>)
    data class NormalizedItem(val id:String,val title:String,val poster:String?=null,val type:String?=null,
        val year:Int?=null,val rating:Double?=null,val genre:List<String> = emptyList())
    data class NormalizedStream(val name:String,val title:String,val url:String,val quality:String?=null,
        val type:String,val headers:Map<String,String> = emptyMap(),val subtitles:List<ExtensionEngine.Subtitle> = emptyList())
    data class Diagnostic(val at:Long,val provider:String,val level:String,val reason:String)
    data class Health(val status:Status,val latencyMs:Long?,val checkedAt:Long,val ok:Int,val total:Int,val failures:Int)

    private val health= mutableMapOf<String,Health>()
    private val logs= mutableListOf<Diagnostic>()
    private val failures= mutableMapOf<String,Int>()
    @Volatile private var diagnosticsEnabled=true
    fun setDiagnosticsEnabled(value:Boolean){diagnosticsEnabled=value}
    @Synchronized fun clearDiagnostics(){logs.clear()}

    @Synchronized fun health(id:String)=health[id] ?: Health(Status.UNKNOWN,null,0,0,0,0)
    @Synchronized fun diagnostics()=logs.toList()
    @Synchronized fun record(id:String,ok:Boolean,latency:Long?,reason:String="") {
        val old=health(id); val fail=if(ok)0 else old.failures+1
        failures[id]=fail
        val total=old.total+1; val successes=old.ok+(if(ok)1 else 0)
        val status=if(ok){if((latency?:0)>2500)Status.SLOW else Status.ONLINE}else if(fail>=5)Status.PAUSED else Status.ERROR
        health[id]=Health(status,latency,System.currentTimeMillis(),successes,total,fail)
        if(fail>=5) ExtensionEngine.setProviderEnabled(id,false)
        if(diagnosticsEnabled) {
            logs.add(0,Diagnostic(System.currentTimeMillis(),id,if(ok)"SUCCESS" else "ERROR",if(ok)"OK ${latency ?: 0}ms" else sanitize(reason)))
            while(logs.size>100)logs.removeAt(logs.lastIndex)
        }
    }
    /** Adds metadata-only addon HTTP diagnostics to the shared, copyable local log buffer. */
    @Synchronized fun recordAddonHttpDiagnostic(method:String, statusCode:Int, contentType:String, bodyBytes:Int) {
        try {
            if(!diagnosticsEnabled) return
            val safeMethod = method.uppercase().takeIf { it == "GET" || it == "POST" } ?: "UNKNOWN"
            val safeStatus = statusCode.takeIf { it in 100..599 } ?: 0
            // Accept only a MIME type and optional charset. Never persist arbitrary header text.
            val safeContentType = contentType.trim().take(120).takeIf {
                Regex("""(?i)^[a-z0-9!#                Regex("(?i)^[a-z0-9!#    /** Adds playback lifecycle diagnostics to the same local panel used by provider sync. */^_.+-]+/[a-z0-9!#    /** Adds playback lifecycle diagnostics to the same local panel used by provider sync. */^_.+-]+(?:\\\\s*;\\\\s*charset=[a-z0-9._-]+)?$").matches(it)^_.+-]+/[a-z0-9!#                Regex("(?i)^[a-z0-9!#    /** Adds playback lifecycle diagnostics to the same local panel used by provider sync. */^_.+-]+/[a-z0-9!#    /** Adds playback lifecycle diagnostics to the same local panel used by provider sync. */^_.+-]+(?:\\\\s*;\\\\s*charset=[a-z0-9._-]+)?$").matches(it)^_.+-]+(?:\s*;\s*charset=[a-z0-9._-]+)?$""").matches(it)
            } ?: "unknown"
            val safeBodyBytes = bodyBytes.coerceAtLeast(0)
            logs.add(0, Diagnostic(
                System.currentTimeMillis(),
                "SMflixAddonHTTP",
                "INFO",
                "method=$safeMethod status=$safeStatus contentType=$safeContentType bodyBytes=$safeBodyBytes"
            ))
            while(logs.size > 100) logs.removeAt(logs.lastIndex)
        } catch (_: Throwable) {
            // Diagnostics must never affect provider execution or playback.
        }
    }

    /** Adds playback lifecycle diagnostics to the same local panel used by provider sync. */
    /**
     * Best-effort playback diagnostics. All log-list access is serialized by this object's
     * monitor (diagnostics(), clearDiagnostics(), record(), recordAttempt() and this method).
     * Diagnostics must never be allowed to interrupt playback, including on malformed input.
     */
    @Synchronized fun recordPlaybackDiagnostic(provider:String, level:String, reason:String) {
        try {
            if(!diagnosticsEnabled) return
            val normalized = when(level.uppercase()) {
                "ERROR" -> "ERROR"
                "WARN", "WARNING" -> "WARN"
                "SUCCESS" -> "SUCCESS"
                else -> "INFO"
            }
            logs.add(0, Diagnostic(System.currentTimeMillis(), provider.take(80), normalized, sanitize(reason, 4096)))
            while(logs.size > 100) logs.removeAt(logs.lastIndex)
        } catch (_: Throwable) {
            // Diagnostics are deliberately non-critical and must never crash playback.
        }
    }

    /** Records each stream candidate without changing aggregate provider health counters. */
    @Synchronized fun recordAttempt(
        id:String,
        ok:Boolean,
        latency:Long?,
        reason:String="",
        httpCode:Int?=null
    ) {
        if(!diagnosticsEnabled) return
        val detail=if(ok) "Stream candidate accepted ${latency ?: 0}ms"
            else listOfNotNull(httpCode?.let { "HTTP $it" }, sanitize(reason).takeIf { it.isNotBlank() })
                .joinToString(": ").ifBlank { "Stream candidate rejected" }
        logs.add(0,Diagnostic(System.currentTimeMillis(),id,if(ok)"SUCCESS" else "WARNING",detail))
        while(logs.size>100)logs.removeAt(logs.lastIndex)
    }

    private fun sanitize(s:String, maxLength:Int=220)=s.replace(Regex("https?://\\S+"),"[URL]").replace(Regex("(?i)(token|api[_-]?key|authorization)=?[^&\\s]+"),"$1=[REDACTED]").take(maxLength)

    fun validateRemoteUrl(address:String): URL {
        val parsed=URL(address)
        require(parsed.protocol.equals("https",true)||parsed.protocol.equals("http",true)){"Only HTTP(S) media URLs are supported"}
        require(parsed.userInfo==null&&parsed.host.isNotBlank()){"Invalid remote URL"}
        val host=parsed.host.lowercase()
        require(host !in setOf("localhost","localhost.localdomain")){"Local host blocked"}
        val ips=InetAddress.getAllByName(parsed.host)
        require(ips.isNotEmpty()&&ips.all{!it.isAnyLocalAddress&&!it.isLoopbackAddress&&!it.isLinkLocalAddress&&!it.isSiteLocalAddress&&!it.isMulticastAddress}){"Private network address blocked"}
        return parsed
    }

    fun isDirectMedia(url:String):Boolean {
        val path=url.substringBefore('?').lowercase()
        return listOf(".m3u8",".mp4",".mkv",".mpd",".m3u").any{path.endsWith(it)}
    }
    fun parsePlaylist(text:String,base:String):List<NormalizedStream> {
        val out= mutableListOf<NormalizedStream>(); var title="Playlist item"
        text.lineSequence().map{it.trim()}.filter{it.isNotEmpty()}.forEach { line ->
            if(line.startsWith("#EXTINF",true)) title=line.substringAfter(',',"Playlist item").trim()
            else if(!line.startsWith("#")) {
                val resolved=runCatching{URL(URL(base),line).toString()}.getOrDefault(line)
                val safe=runCatching{validateRemoteUrl(resolved)}.isSuccess
                if(safe&&(resolved.startsWith("http://",true)||resolved.startsWith("https://",true))) {
                    out.add(NormalizedStream("Playlist",title,resolved,null,if(resolved.substringBefore('?').endsWith(".m3u8",true))"HLS" else "HTTP"))
                    title="Playlist item"
                }
            }
        }
        return out
    }
    fun testUrl(address:String):Detection {
        val started=System.nanoTime()
        val url=address.trim()
        require(url.startsWith("https://",true)||url.startsWith("http://",true)){"Only HTTP(S) URLs are supported"}
        val lower=url.substringBefore('?').lowercase()
        if(lower.endsWith(".js")||lower.endsWith(".mjs")||lower.endsWith(".zip")||lower.endsWith(".cs3"))
            return Detection(Kind.QUARANTINED,0,0,"","Executable package quarantined",emptySet(),emptyList())
        validateRemoteUrl(url)
        if(isDirectMedia(url) && !lower.endsWith(".m3u")) return Detection(Kind.DIRECT_MEDIA,0,0,"","Direct media URL",setOf("Streams"),emptyList())
        val body=fetch(url)
        val elapsed=(System.nanoTime()-started)/1_000_000
        if(lower.endsWith(".m3u") || body.trimStart().startsWith("#EXTM3U"))
            return Detection(Kind.PLAYLIST,elapsed,parsePlaylist(body,url).size,body.take(12000),"M3U playlist",setOf("Streams"),emptyList())
        val json=if(body.trimStart().startsWith("[")) JSONObject().put("plugins",JSONArray(body)) else JSONObject(body)
        val kind=when {
            ExtensionEngine.isManifestPayload(url,json) -> Kind.MANIFEST
            json.has("plugins")||json.has("providers")||json.has("addons")||json.has("extensions")||json.has("items")&&json.opt("items") is JSONArray -> Kind.REPOSITORY
            else -> Kind.REST_JSON
        }
        val caps= mutableSetOf<String>()
        if(kind==Kind.MANIFEST) {
            val a=json.optJSONArray("resources")?:JSONArray()
            for(i in 0 until a.length()) { val x=a.opt(i); val n=if(x is JSONObject)x.optString("name") else x.toString(); when(n.lowercase()){"catalog"->caps.add("Catalogs");"meta"->caps.add("Metadata");"stream"->caps.add("Streams");"subtitles"->caps.add("Subtitles")} }
            if((json.optJSONArray("catalogs")?.length()?:0)>0) caps.add("Catalogs")
        } else if(kind==Kind.REST_JSON) caps.add("Metadata")
        val samples=json.optJSONArray("metas")?:json.optJSONArray("items")?:json.optJSONArray("plugins")?:json.optJSONArray("providers")
        val count=samples?.length()?:if(json.has("title")||json.has("name"))1 else 0
        val endpoints=if(kind==Kind.MANIFEST) listOf("catalog","meta","stream","subtitles").filter { key -> caps.contains(when(key){"catalog"->"Catalogs";"meta"->"Metadata";"stream"->"Streams";else->"Subtitles"}) } else emptyList()
        return Detection(kind,elapsed,count,body.take(12000),json.optString("name").ifBlank{json.optString("title").ifBlank{"JSON source"}},caps,endpoints)
    }
    fun normalize(o:JSONObject):NormalizedItem? {
        val title=o.optString("title").ifBlank{o.optString("name")}
        if(title.isBlank())return null
        val genres=when(val g=o.opt("genre")){is JSONArray->(0 until g.length()).map{g.optString(it)};is String->g.split(",").map{it.trim()}.filter{it.isNotBlank()};else->emptyList()}
        return NormalizedItem(o.optString("id").ifBlank{title},title,o.optString("poster").ifBlank{o.optString("image")}.ifBlank{null},
            o.optString("type").ifBlank{o.optString("media_type")}.ifBlank{null},o.optString("year").take(4).toIntOrNull(),
            o.optString("rating").toDoubleOrNull(),genres)
    }
    fun mapRestStreams(json:JSONObject,provider:String):List<NormalizedStream> {
        val array=json.optJSONArray("streams")?:json.optJSONArray("items")?:json.optJSONArray("results")?:JSONArray()
        return (0 until array.length()).mapNotNull { i ->
            val o=array.optJSONObject(i)?:return@mapNotNull null
            val link=o.optString("url").ifBlank{o.optString("stream")}.ifBlank{o.optString("link")}
            if(link.isBlank())null else NormalizedStream(o.optString("name").ifBlank{provider},o.optString("title").ifBlank{provider},link,
                o.optString("quality").ifBlank{null},when {
                    link.substringBefore('?').endsWith(".mpd",true) -> "DASH"
                    link.substringBefore('?').endsWith(".m3u8",true) -> "HLS"
                    else -> "MP4"
                })
        }
    }
    private fun fetch(address:String):String =
        ExtensionEngine.fetchText(address, "application/json, text/plain, */*")
}
