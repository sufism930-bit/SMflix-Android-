package com.smflix.android

import com.smflix.android.data.addons.AddonRuntimeMappers
import com.smflix.android.data.addons.AddonRuntimeEventBus
import com.smflix.android.data.addons.AddonRuntimeMappers.toContract
import com.smflix.android.data.addons.AddonRuntimeMappers.toUniversalModel
import com.smflix.android.domain.addons.AddonProviderDiagnostic
import com.smflix.android.domain.addons.AddonProviderHealth
import com.smflix.android.domain.addons.AddonStream
import com.smflix.android.domain.addons.AddonSubtitle
import com.smflix.android.domain.addons.AddonRuntimeEvent

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.net.InetAddress
import java.io.BufferedReader
import java.io.InputStreamReader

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
        val type:String,val headers:Map<String,String> = emptyMap(),val subtitles:List<AddonSubtitle> = emptyList())
    data class Diagnostic(val at:Long,val provider:String,val level:String,val reason:String)
    data class Health(val status:Status,val latencyMs:Long?,val checkedAt:Long,val ok:Int,val total:Int,val failures:Int)

    private const val TIMEOUT=8000
    private const val MAX_BYTES=2*1024*1024
    private val health= mutableMapOf<String,Health>()
    private val logs= mutableListOf<Diagnostic>()
    private val failures= mutableMapOf<String,Int>()
    @Volatile private var diagnosticsEnabled=true
    fun setDiagnosticsEnabled(value:Boolean){diagnosticsEnabled=value}
    @Synchronized fun clearDiagnostics(){logs.clear()}

    @Synchronized fun health(id:String)=health[id] ?: Health(Status.UNKNOWN,null,0,0,0,0)
    @Synchronized fun diagnostics()=logs.toList()
    /** Domain-facing health snapshot; legacy engine models remain source-compatible. */
    fun healthContract(id:String): AddonProviderHealth = AddonRuntimeMappers.run { health(id).toContract() }
    /** Domain-facing sanitized diagnostics snapshot. */
    fun diagnosticsContracts(): List<AddonProviderDiagnostic> = diagnostics().map { AddonRuntimeMappers.run { it.toContract() } }
    @Synchronized fun record(id:String,ok:Boolean,latency:Long?,reason:String="") {
        val old=health(id); val fail=if(ok)0 else old.failures+1
        failures[id]=fail
        val total=old.total+1; val successes=old.ok+(if(ok)1 else 0)
        val status=if(ok){if((latency?:0)>2500)Status.SLOW else Status.ONLINE}else if(fail>=5)Status.PAUSED else Status.ERROR
        health[id]=Health(status,latency,System.currentTimeMillis(),successes,total,fail)
        if(fail>=5) AddonRuntimeEventBus.publish(AddonRuntimeEvent.PauseProvidersRequested(id))
        if(diagnosticsEnabled) {
            logs.add(0,Diagnostic(System.currentTimeMillis(),id,if(ok)"SUCCESS" else "ERROR",if(ok)"OK ${latency ?: 0}ms" else sanitize(reason)))
            while(logs.size>100)logs.removeAt(logs.lastIndex)
        }
    }
    private fun sanitize(s:String)=s.replace(Regex("https?://\\S+"),"[URL]").replace(Regex("(?i)(token|api[_-]?key|authorization)=?[^&\\s]+"),"$1=[REDACTED]").take(220)

    fun validateRemoteUrl(address:String) {
        val parsed=URL(address)
        require(parsed.protocol.equals("https",true)||parsed.protocol.equals("http",true)){"Only HTTP(S) media URLs are supported"}
        require(parsed.userInfo==null&&parsed.host.isNotBlank()){"Invalid remote URL"}
        val host=parsed.host.lowercase()
        require(host !in setOf("localhost","localhost.localdomain")){"Local host blocked"}
        val ips=InetAddress.getAllByName(parsed.host)
        require(ips.isNotEmpty()&&ips.all{!it.isAnyLocalAddress&&!it.isLoopbackAddress&&!it.isLinkLocalAddress&&!it.isSiteLocalAddress&&!it.isMulticastAddress}){"Private network address blocked"}
    }

    fun isDirectMedia(url:String):Boolean {
        val path=url.substringBefore('?').lowercase()
        return listOf(".m3u8",".mp4",".mkv",".mpd",".m3u").any{path.endsWith(it)}
    }
    /** Parse playlists into engine-neutral domain streams. URL safety checks are unchanged. */
    fun parsePlaylistContracts(text:String,base:String):List<AddonStream> {
        val out = mutableListOf<AddonStream>()
        var title = "Playlist item"
        text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.forEach { line ->
            if (line.startsWith("#EXTINF", true)) title = line.substringAfter(',', "Playlist item").trim()
            else if (!line.startsWith("#")) {
                val resolved = runCatching { URL(URL(base), line).toString() }.getOrDefault(line)
                val safe = runCatching { validateRemoteUrl(resolved) }.isSuccess
                if (safe && (resolved.startsWith("http://", true) || resolved.startsWith("https://", true))) {
                    out.add(AddonStream(
                        name = "Playlist",
                        title = title,
                        url = resolved,
                        type = if (resolved.substringBefore('?').endsWith(".m3u8", true)) "HLS" else "HTTP"
                    ))
                    title = "Playlist item"
                }
            }
        }
        return out
    }

    /** Compatibility API retained for existing playback and UI callers. */
    fun parsePlaylist(text:String,base:String):List<NormalizedStream> =
        parsePlaylistContracts(text, base).map { AddonRuntimeMappers.run { it.toUniversalModel() } }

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
            StremioManifestDetector.isManifestPayload(url,json) -> Kind.MANIFEST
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
    /** Normalize REST stream payloads directly into the shared domain contract. */
    fun mapRestStreamContracts(json:JSONObject,provider:String):List<AddonStream> {
        val array = json.optJSONArray("streams") ?: json.optJSONArray("items") ?: json.optJSONArray("results") ?: JSONArray()
        return (0 until array.length()).mapNotNull { i ->
            val o = array.optJSONObject(i) ?: return@mapNotNull null
            val link = o.optString("url").ifBlank { o.optString("stream") }.ifBlank { o.optString("link") }
            if (link.isBlank()) null else AddonStream(
                name = o.optString("name").ifBlank { provider },
                title = o.optString("title").ifBlank { provider },
                url = link,
                quality = o.optString("quality").ifBlank { null },
                type = when {
                    link.substringBefore('?').endsWith(".mpd", true) -> "DASH"
                    link.substringBefore('?').endsWith(".m3u8", true) -> "HLS"
                    else -> "MP4"
                }
            )
        }
    }

    /** Compatibility API retained for existing engine consumers. */
    fun mapRestStreams(json:JSONObject,provider:String):List<NormalizedStream> =
        mapRestStreamContracts(json, provider).map { AddonRuntimeMappers.run { it.toUniversalModel() } }

    private fun fetch(address:String):String {
        var current=address
        repeat(4) { hop ->
            val parsed=URL(current); require(parsed.userInfo==null){"URL credentials are not allowed"}
            val host=parsed.host.lowercase(); require(host !in setOf("localhost","localhost.localdomain")){"Local host blocked"}
            val ips=InetAddress.getAllByName(parsed.host)
            require(ips.isNotEmpty()&&ips.all{!it.isAnyLocalAddress&&!it.isLoopbackAddress&&!it.isLinkLocalAddress&&!it.isSiteLocalAddress&&!it.isMulticastAddress}){"Private network address blocked"}
            val c=parsed.openConnection() as HttpURLConnection
            try {
                c.instanceFollowRedirects=false;c.connectTimeout=TIMEOUT;c.readTimeout=TIMEOUT
                c.setRequestProperty("Accept","application/json, text/plain, */*")
                val code=c.responseCode
                if(code in 300..399) { require(hop<3){"Too many redirects"};current=URL(parsed,c.getHeaderField("Location")?:error("Redirect missing location")).toString();return@repeat }
                require(code in 200..299){"HTTP $code"}
                val stream=c.inputStream
                return BufferedReader(InputStreamReader(stream,Charsets.UTF_8)).use { r ->
                    val b=StringBuilder();val buf=CharArray(4096);var n=0
                    while(true){val k=r.read(buf);if(k<0)break;n+=k;require(n<=MAX_BYTES){"Response exceeds 2MB"};b.append(buf,0,k)}
                    b.toString()
                }
            } finally { c.disconnect() }
        }
        error("Redirect did not resolve")
    }
}
