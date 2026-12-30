package com.smflix.android

import android.content.Context
import android.widget.Toast
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private val HubBg=Color(0xFF05070A)
private val HubSurface=Color(0xFF141A22)
private val HubCyan=Color(0xFF12C2E9)
private val HubCoral=Color(0xFFFF4E2A)

@Composable
fun UniversalExtensionHub(fg:Color,prefs:android.content.SharedPreferences,profile:String="Main Profile",onPlayDirect:(String)->Unit={}) {
    val context= LocalContext.current
    val scope= rememberCoroutineScope()
    var url by remember{mutableStateOf("")}
    var name by remember{mutableStateOf("")}
    var testing by remember{mutableStateOf(false)}
    var installing by remember{mutableStateOf(false)}
    var detection by remember{mutableStateOf<UniversalProviderEngine.Detection?>(null)}
    var error by remember{mutableStateOf<String?>(null)}
    var filter by remember{mutableStateOf("All")}
    var safe by remember{mutableStateOf(prefs.getBoolean("addons_safe_mode",true))}
    var tracking by remember{mutableStateOf(prefs.getBoolean("addons_tracking_enabled",true))}
    val sourcePrefsKey=remember(profile) { if(profile=="Main Profile") "smflix_addons" else "smflix_addons_profile_"+profile.lowercase().replace(Regex("[^a-z0-9]+"),"_") }
    var sources by remember(profile){mutableStateOf(loadHubSources(prefs,sourcePrefsKey))}
    var restName by remember{mutableStateOf("")}
    var restBase by remember{mutableStateOf("")}
    var restCatalog by remember{mutableStateOf("catalog")}
    var restSearch by remember{mutableStateOf("search")}
    var restMeta by remember{mutableStateOf("meta")}
    var restStreams by remember{mutableStateOf("streams")}
    var restItemsPath by remember{mutableStateOf("items")}
    var restTitleField by remember{mutableStateOf("title")}
    var restIdField by remember{mutableStateOf("id")}
    var restPosterField by remember{mutableStateOf("poster")}
    var restTypeField by remember{mutableStateOf("type")}
    var restYearField by remember{mutableStateOf("year")}
    var restRatingField by remember{mutableStateOf("rating")}
    var restGenreField by remember{mutableStateOf("genre")}
    var restStreamField by remember{mutableStateOf("url")}
    var restAuthMode by remember{mutableStateOf("NONE")}
    var restAuthName by remember{mutableStateOf("Authorization")}
    var restHeaders by remember{mutableStateOf("{}")}
    var restSecret by remember{mutableStateOf("")}
    var showRestSecret by remember{mutableStateOf(false)}
    var restBusy by remember{mutableStateOf(false)}
    var restMessage by remember{mutableStateOf<String?>(null)}
    var restConfigs by remember(profile){mutableStateOf(ExtensionRestRuntime.configs(context,profile))}
    var logFilter by remember{mutableStateOf("All")}
    var testingAll by remember{mutableStateOf(false)}
    var refreshTick by remember{mutableIntStateOf(0)}
    var sourceReloadToken by remember{mutableIntStateOf(0)}
    var syncingUrls by remember{mutableStateOf<Set<String>>(emptySet())}
    var lastBackup by remember(profile){mutableLongStateOf(prefs.getLong("addons_last_backup_"+profile.lowercase().replace(Regex("[^a-z0-9]+"),"_"),0L))}
    var selected by remember{mutableStateOf<JSONObject?>(null)}
    fun persist(){prefs.edit().putString(sourcePrefsKey,JSONArray().apply{sources.forEach{put(it)}}.toString()).apply()}
    fun refresh(){sources=loadHubSources(prefs,sourcePrefsKey);refreshTick++}
    fun currentRestConfig():ExtensionRestRuntime.Config {
        val id=restBase.trim().trimEnd('/').hashCode().toUInt().toString(16)
        return ExtensionRestRuntime.Config(id=id,name=restName.ifBlank{"REST provider"},baseUrl=restBase.trim(),
            catalogPath=restCatalog,searchPath=restSearch,metaPath=restMeta,streamsPath=restStreams,
            authMode=restAuthMode,authName=restAuthName,itemsPath=restItemsPath,idField=restIdField,
            titleField=restTitleField,posterField=restPosterField,typeField=restTypeField,yearField=restYearField,ratingField=restRatingField,genreField=restGenreField,streamUrlField=restStreamField,headersJson=restHeaders)
    }
    LaunchedEffect(safe){ExtensionEngine.setSafeMode(safe)}
    LaunchedEffect(tracking){UniversalProviderEngine.setDiagnosticsEnabled(tracking)}
    LaunchedEffect(profile,safe,sourceReloadToken) {
        ExtensionEngine.deactivateAllProviders()
        val profileSources=sources.toList()
        if(!safe) withContext(Dispatchers.IO) {
            profileSources.filter{it.optBoolean("enabled",true)}.forEach { entry ->
                val sourceUrl=entry.optString("url").trim()
                if(sourceUrl.isNotBlank()) {
                    runCatching {
                        val installed=if(ExtensionEngine.state().repositories.any{it.url==sourceUrl})
                            ExtensionEngine.refreshRepository(sourceUrl) else ExtensionEngine.install(sourceUrl)
                        val snapshot=ExtensionEngine.state()
                        val indexedRepository=snapshot.repositories.firstOrNull{it.url==sourceUrl}
                        if(indexedRepository!=null) {
                            val adapter=RepoIndexAdapter(indexedRepository)
                            if(entry.optBoolean("trust_unverified",false)) RepositoryTrustStore.restore(context,adapter)
                            else ExtensionEngine.setProvidersEnabledByUrl(sourceUrl,false)
                        } else {
                            snapshot.providers.filter{it.url==sourceUrl && it.repositoryUrl==null &&
                                it.format==ExtensionEngine.Format.MANIFEST}.forEach{ExtensionEngine.setProviderEnabled(it.id,true)}
                        }
                        if(installed.isEmpty()) error("No provider entries were installed from this source")
                    }.onFailure{ExtensionEngine.recordFailure(sourceUrl,it)}
                }
            }
        }
        refreshTick++
    }
    val exportLauncher=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri:Uri? ->
        if(uri!=null) scope.launch {
            val engineBackup=ExtensionEngine.exportBackup()
            val sourceUrls=sources.map{it.optString("url")}.toSet()
            val allProviders=engineBackup.optJSONArray("providers")?:JSONArray()
            engineBackup.put("providers",JSONArray().apply{
                for(i in 0 until allProviders.length()) {
                    val provider=allProviders.optJSONObject(i)?:continue
                    if(provider.optString("url") in sourceUrls || provider.optString("repositoryUrl") in sourceUrls) put(provider)
                }
            })
            val allRepositories=engineBackup.optJSONArray("repositories")?:JSONArray()
            engineBackup.put("repositories",JSONArray().apply{
                for(i in 0 until allRepositories.length()) {
                    val repository=allRepositories.optJSONObject(i)?:continue
                    if(repository.optString("url") in sourceUrls) put(repository)
                }
            })
            val backup=JSONObject().put("schemaVersion",1).put("profile",profile)
                .put("engine",engineBackup)
                .put("hubSources",JSONArray().apply{sources.forEach{put(it)}})
                .put("restProviders",ExtensionRestRuntime.exportConfigs(context,profile))
            val result=withContext(Dispatchers.IO){runCatching{
                context.contentResolver.openOutputStream(uri)?.use{it.write(backup.toString(2).toByteArray(Charsets.UTF_8))}
                    ?:error("Could not open backup destination")
            }}
            if(result.isSuccess) {
                lastBackup=System.currentTimeMillis()
                prefs.edit().putLong("addons_last_backup_"+profile.lowercase().replace(Regex("[^a-z0-9]+"),"_"),lastBackup).apply()
            }
            Toast.makeText(context,if(result.isSuccess)"Backup exported" else "Export failed: ${result.exceptionOrNull()?.message}",Toast.LENGTH_LONG).show()
        }
    }
    val importLauncher=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri:Uri? ->
        if(uri!=null) scope.launch {
            val result=withContext(Dispatchers.IO){runCatching{
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use{JSONObject(it.readText())}
                    ?:error("Could not read selected backup")
            }}
            result.onSuccess{backup->
                runCatching {
                    val engineBackup=backup.optJSONObject("engine")?:backup
                    ExtensionEngine.importBackup(engineBackup)
                    val restoredSafe=engineBackup.optBoolean("safeMode",true)
                    safe=restoredSafe
                    prefs.edit().putBoolean("addons_safe_mode",restoredSafe).apply()
                    val imported=backup.optJSONArray("hubSources")
                    if(imported!=null) sources=(0 until imported.length()).mapNotNull{imported.optJSONObject(it)?.let{obj->JSONObject(obj.toString())}}
                    persist()
                    backup.optJSONArray("restProviders")?.let{ExtensionRestRuntime.importConfigs(context,it,profile)}
                    restConfigs=ExtensionRestRuntime.configs(context,profile)
                    sourceReloadToken++
                    refresh()
                }.onSuccess{Toast.makeText(context,"Backup restored • secrets stay on this device",Toast.LENGTH_LONG).show()}
                    .onFailure{Toast.makeText(context,"Restore failed: ${it.message}",Toast.LENGTH_LONG).show()}
            }.onFailure{Toast.makeText(context,"Import failed: ${it.message}",Toast.LENGTH_LONG).show()}
        }
    }
    Column(Modifier.fillMaxSize().background(HubBg)) {
        LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            item {
                Text("Add-ons & Extensions",color=fg,fontSize=23.sp,fontWeight=FontWeight.Black)
                Text("Universal Provider Engine • local diagnostics",color=HubCyan,fontSize=11.sp)
            }
            item {
                Column(Modifier.fillMaxWidth().background(HubSurface,RoundedCornerShape(18.dp)).padding(14.dp),verticalArrangement=Arrangement.spacedBy(9.dp)) {
                    Text("UNIVERSAL INSTALL",color=HubCyan,fontSize=10.sp,fontWeight=FontWeight.Bold,letterSpacing=1.2.sp)
                    OutlinedTextField(name,{name=it},label={Text("Display name")},singleLine=true,modifier=Modifier.fillMaxWidth())
                    OutlinedTextField(url,{url=it;detection=null;error=null},label={Text("Manifest / repository / JSON / media URL")},singleLine=true,modifier=Modifier.fillMaxWidth())
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(enabled=url.isNotBlank()&&!testing&&(!safe||detection?.kind==UniversalProviderEngine.Kind.DIRECT_MEDIA||detection?.kind==UniversalProviderEngine.Kind.PLAYLIST),onClick={
                            testing=true;error=null
                            scope.launch {
                                val result=withContext(Dispatchers.IO){runCatching{UniversalProviderEngine.testUrl(url)}}
                                result.onSuccess{detection=it;UniversalProviderEngine.record(url,true,it.elapsedMs)}.onFailure{error=it.message?: "URL test failed";UniversalProviderEngine.record(url,false,null,error?:"URL test failed")}
                                testing=false
                            }
                        },modifier=Modifier.weight(1f)){Text(if(testing)"Testing…" else "Test URL")}
                        Button(enabled=detection!=null&&!installing&&!safe&&detection?.kind in setOf(UniversalProviderEngine.Kind.MANIFEST,UniversalProviderEngine.Kind.REPOSITORY),onClick={
                            installing=true
                            scope.launch {
                                val result=withContext(Dispatchers.IO){runCatching{ExtensionEngine.install(url)}}
                                result.onSuccess { installed ->
                                    val manifestCount=installed.count{it.format==ExtensionEngine.Format.MANIFEST}
                                    if(manifestCount>0) installed.filter{it.format==ExtensionEngine.Format.MANIFEST && it.repositoryUrl==null}
                                        .forEach{ExtensionEngine.setProviderEnabled(it.id,true)}
                                    UniversalProviderEngine.record(url,true,detection?.elapsedMs)
                                    val item=JSONObject().put("name",name.ifBlank{detection?.title?: "Custom source"}).put("url",url.trim())
                                        .put("enabled",manifestCount>0).put("category",detection?.kind?.name?: "Unknown")
                                    sources=sources.filterNot{it.optString("url")==url.trim()}+item;persist()
                                    refreshTick++
                                    val note=if(manifestCount>0)"Source added • $manifestCount provider(s) installed and enabled"
                                        else "Repository indexed • no supported manifest providers; executable packages remain quarantined"
                                    Toast.makeText(context,note,Toast.LENGTH_LONG).show()
                                    url="";name="";detection=null
                                }.onFailure{
                                    error=it.message?: "Install failed"
                                    ExtensionEngine.recordFailure(url,it)
                                }
                                installing=false
                            }
                        },colors=ButtonDefaults.buttonColors(containerColor=HubCyan,contentColor=HubBg),modifier=Modifier.weight(1f)){Text(if(installing)"Installing…" else "Install")}
                    }
                    detection?.let { d ->
                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            AssistChip(onClick={},label={Text(d.kind.name.replace('_',' '))})
                            Text("${d.elapsedMs} ms • ${d.sampleCount} sample(s)",color=fg,fontSize=10.sp)
                        }
                        Text("Detected: ${d.title}",color=fg,fontSize=12.sp)
                        if(d.capabilities.isNotEmpty()) Text("Capabilities: ${d.capabilities.joinToString()}",color=HubCyan,fontSize=10.sp)
                        if(d.endpoints.isNotEmpty()) Text("Routes: ${d.endpoints.joinToString()}",color=fg,fontSize=10.sp)
                        if(d.kind==UniversalProviderEngine.Kind.QUARANTINED) Text("Executable module imported as quarantined only; it will not run in the app.",color=HubCoral,fontSize=10.sp)
                        if(d.kind==UniversalProviderEngine.Kind.DIRECT_MEDIA||d.kind==UniversalProviderEngine.Kind.PLAYLIST) {
                            Text("Direct media/playlist detected. Open it in the SMflix player.",color=HubCyan,fontSize=10.sp)
                            Button(onClick={onPlayDirect(url.trim())},modifier=Modifier.fillMaxWidth()){Text("Play in SMflix Player")}
                        }
                    }
                    error?.let{Text(it,color=HubCoral,fontSize=11.sp)}
                }
            }
            item {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text("INSTALLED SOURCES (${sources.size})",color=HubCyan,fontSize=10.sp,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
                    TextButton(onClick={exportLauncher.launch("SMflix-backup.json")}){Text("Export")}
                    TextButton(onClick={importLauncher.launch(arrayOf("application/json","text/json"))}){Text("Import")}
                    TextButton(enabled=!testingAll&&!safe,onClick={
                        testingAll=true
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                sources.forEach { src ->
                                    val sourceUrl=src.optString("url")
                                    if(sourceUrl.isNotBlank()) {
                                        val result=runCatching{UniversalProviderEngine.testUrl(sourceUrl)}
                                        result.onSuccess{UniversalProviderEngine.record(sourceUrl,true,it.elapsedMs)}
                                            .onFailure{UniversalProviderEngine.record(sourceUrl,false,null,it.message?: "Test All failed")}
                                    }
                                }
                                ExtensionRestRuntime.configs(context,profile).forEach { cfg ->
                                    val result=runCatching{ExtensionRestRuntime.test(context,cfg,profile)}
                                    UniversalProviderEngine.record("rest:${cfg.id}",result.isSuccess,null,result.exceptionOrNull()?.message?: "")
                                }
                            }
                            testingAll=false;refresh()
                            Toast.makeText(context,"Test All completed",Toast.LENGTH_SHORT).show()
                        }
                    }){Text(if(testingAll)"Testing…" else "Test All")}
                }
                Row(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                    listOf("All","Streams","Catalogs","Subtitles","Metadata").forEach{f->FilterChip(filter==f,{filter=f},label={Text(f,fontSize=9.sp)})}
                }
            }
            items(sources.indices.toList(),key={i->"${i}:${sources[i].optString("url")}"}) { i ->
                val item=sources[i];val sourceUrl=item.optString("url")
                val engineState=ExtensionEngine.state()
                val linkedProviders=engineState.providers.filter{it.url==sourceUrl || it.repositoryUrl==sourceUrl}
                val manifestProviders=linkedProviders.filter{it.format==ExtensionEngine.Format.MANIFEST}
                val jsProviders=linkedProviders.filter{it.format==ExtensionEngine.Format.JS_QUARANTINED}
                val apertureProviders=linkedProviders.filter{it.format==ExtensionEngine.Format.JS_QUARANTINED&&it.repoEntry?.optString("ecosystem").equals("aperture",true)}
                val provider=manifestProviders.firstOrNull()
                val repository=engineState.repositories.firstOrNull{it.url==sourceUrl}
                val repositoryPresent=repository!=null
                val isSyncing=sourceUrl in syncingUrls
                val sourceEnabled=item.optBoolean("enabled",false) &&
                    (manifestProviders.any{it.enabled} || jsProviders.any{it.enabled} ||
                        (repositoryPresent && item.optBoolean("trust_unverified",false)))
                val caps=linkedProviders.flatMap{it.categories}.distinct().map{it.name}
                val matches=filter=="All"||caps.any{it.equals(filter,true)}||item.optString("category").contains(filter,true)
                if(matches) Column(Modifier.fillMaxWidth().background(HubSurface,RoundedCornerShape(16.dp)).padding(12.dp)) {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).background(when(UniversalProviderEngine.health(sourceUrl).status){UniversalProviderEngine.Status.ONLINE->Color(0xFF36D399);UniversalProviderEngine.Status.SLOW->Color(0xFFFBBF24);UniversalProviderEngine.Status.ERROR->HubCoral;UniversalProviderEngine.Status.PAUSED->Color.Gray;else->Color.Gray},RoundedCornerShape(50)))
                        Column(Modifier.weight(1f).padding(start=9.dp)) {
                            Text(item.optString("name"),color=fg,fontWeight=FontWeight.SemiBold,fontSize=13.sp)
                            val categoryLabel=item.optString("category").ifBlank{"SOURCE"}
                            val repositoryMeta=if(repository!=null) listOfNotNull(
                                repository.packageCount.takeIf{it>0}?.let{"${it} items"},
                                repository.version.takeIf{it.isNotBlank()&&it!="unknown"}?.let{"v$it"}
                            ).joinToString(" • ") else ""
                            Text(if(categoryLabel.equals("REPOSITORY",true)) categoryLabel+(if(repositoryMeta.isNotBlank())" • $repositoryMeta" else "") else categoryLabel,
                                color=Color.LightGray,fontSize=9.sp,maxLines=1)
                            Text(sourceUrl,color=Color.LightGray,fontSize=9.sp,maxLines=2)
                            if(apertureProviders.isNotEmpty()) Text(
                                "${apertureProviders.size} Aperture addon(s) indexed • ${caps.filter{it!="OTHER"}.joinToString()} • QuickJS permission required",
                                color=HubCoral,fontSize=9.sp,maxLines=2
                            )
                        }
                        Switch(sourceEnabled,enabled=!isSyncing,onCheckedChange={enabled->
                            if(!enabled) {
                                sources=sources.toMutableList().also{it[i].put("enabled",false)};persist()
                                val affected=ExtensionEngine.setProvidersEnabledByUrl(sourceUrl,false)
                                repository?.let { repo ->
                                    RepoIndexAdapter(repo).entries().filter{it.format==ExtensionEngine.Format.MANIFEST || it.format==ExtensionEngine.Format.JS_QUARANTINED}
                                        .forEach{RepositoryTrustStore.setAllowed(context,RepoIndexAdapter(repo),it.id,false)}
                                }
                                refreshTick++
                                Toast.makeText(context,"Disabled $affected provider(s)",Toast.LENGTH_SHORT).show()
                            } else if(!safe) {
                                syncingUrls=syncingUrls+sourceUrl
                                scope.launch {
                                    val result=withContext(Dispatchers.IO){runCatching{
                                        val installed=if(ExtensionEngine.state().repositories.any{it.url==sourceUrl})
                                            ExtensionEngine.refreshRepository(sourceUrl) else ExtensionEngine.install(sourceUrl)
                                        val snapshot=ExtensionEngine.state()
                                        val indexedRepository=snapshot.repositories.firstOrNull{it.url==sourceUrl}
                                        val active=snapshot.providers.filter{(it.url==sourceUrl||it.repositoryUrl==sourceUrl)&&it.format==ExtensionEngine.Format.MANIFEST}
                                        if(indexedRepository!=null) {
                                            check(item.optBoolean("trust_unverified",false)) {
                                                "Repository indexing is not allowed yet. Enable the repository indexing switch first."
                                            }
                                            RepositoryTrustStore.restore(context,RepoIndexAdapter(indexedRepository))
                                            0
                                        } else if(active.isEmpty()) {
                                            val indexed=ExtensionEngine.state().repositories.any{it.url==sourceUrl}
                                            val quarantined=installed.count{it.format!=ExtensionEngine.Format.MANIFEST}
                                            check(indexed && item.optBoolean("trust_unverified",false)) {
                                                if(quarantined>0) "Repository indexed with $quarantined unverified package(s). Enable Trust / Allow unverified packages to keep the index active."
                                                else "Repository sync completed but returned no installable manifest providers."
                                            }
                                            0
                                        } else {
                                            val directProviders=active.filter{it.repositoryUrl==null}
                                            directProviders.forEach{ExtensionEngine.setProviderEnabled(it.id,true)}
                                            directProviders.size
                                        }
                                    }}
                                    result.onSuccess{count->
                                        val hasManifest=ExtensionEngine.state().providers.any{(it.url==sourceUrl||it.repositoryUrl==sourceUrl)&&it.format==ExtensionEngine.Format.MANIFEST}
                                        sources=sources.toMutableList().also{
                                            it[i].put("enabled",true)
                                            if(hasManifest) it[i].put("category","MANIFEST")
                                        };persist()
                                        ExtensionEngine.state().repositories.firstOrNull{it.url==sourceUrl}?.let{repo->
                                            RepositoryTrustStore.restore(context,RepoIndexAdapter(repo))
                                        }
                                        refreshTick++
                                        val note=if(hasManifest) "Sync complete • $count provider(s) enabled"
                                            else "Repository indexed • choose JS providers for isolated QuickJS execution"
                                        Toast.makeText(context,note,Toast.LENGTH_LONG).show()
                                    }.onFailure{failure->
                                        sources=sources.toMutableList().also{it[i].put("enabled",false)};persist()
                                        ExtensionEngine.recordFailure(sourceUrl,failure)
                                        Toast.makeText(context,"Provider sync failed: ${failure.message?:failure.javaClass.simpleName}",Toast.LENGTH_LONG).show()
                                    }
                                    syncingUrls=syncingUrls-sourceUrl
                                }
                            } else {
                                Toast.makeText(context,"Turn Safe Mode OFF to sync online providers.",Toast.LENGTH_LONG).show()
                            }
                        })
                    }
                    if(repositoryPresent) {
                        Row(verticalAlignment=Alignment.CenterVertically,modifier=Modifier.fillMaxWidth().padding(top=6.dp)) {
                            Column(Modifier.weight(1f).padding(end=8.dp)) {
                                Text("Trust / Allow unverified packages",color=fg,fontSize=10.sp,fontWeight=FontWeight.SemiBold)
                                Text("Allows repository indexing. JS providers still require an individual isolated QuickJS permission below; ZIP / CS3 remain blocked.",color=Color.LightGray,fontSize=9.sp)
                            }
                            Switch(checked=item.optBoolean("trust_unverified",false),onCheckedChange={trusted->
                                sources=sources.toMutableList().also{
                                    it[i].put("trust_unverified",trusted)
                                    if(trusted) it[i].put("enabled",true)
                                    else if(manifestProviders.isEmpty()) it[i].put("enabled",false)
                                }
                                persist()
                                if(!trusted) repository?.let{repo->
                                    val adapter=RepoIndexAdapter(repo)
                                    adapter.entries().filter{it.format==ExtensionEngine.Format.MANIFEST || it.format==ExtensionEngine.Format.JS_QUARANTINED}
                                        .forEach{RepositoryTrustStore.setAllowed(context,adapter,it.id,false)}
                                }
                                if(trusted) Toast.makeText(context,"Repository indexing allowed • choose each manifest provider below to enable it",Toast.LENGTH_LONG).show()
                                refreshTick++
                            })
                        }
                    }
                    if(repository != null && manifestProviders.isNotEmpty()) {
                        Text("MANIFEST PROVIDER PERMISSIONS",color=HubCyan,fontSize=9.sp,fontWeight=FontWeight.Bold,
                            modifier=Modifier.padding(top=9.dp))
                        manifestProviders.forEach { child ->
                            val allowed=RepositoryTrustStore.isAllowed(context,repository.url,child.id)
                            Row(verticalAlignment=Alignment.CenterVertically,modifier=Modifier.fillMaxWidth()) {
                                Column(Modifier.weight(1f).padding(end=8.dp)) {
                                    Text(child.name,color=fg,fontSize=10.sp,fontWeight=FontWeight.SemiBold)
                                    Text("v${child.version} • ${child.categories.joinToString { it.name }}",
                                        color=Color.LightGray,fontSize=9.sp)
                                }
                                Switch(checked=allowed,enabled=item.optBoolean("trust_unverified",false),onCheckedChange={permit->
                                    RepositoryTrustStore.setAllowed(context,RepoIndexAdapter(repository),child.id,permit)
                                    refreshTick++
                                    Toast.makeText(context,
                                        if(permit) "${child.name} allowed" else "${child.name} disabled",
                                        Toast.LENGTH_SHORT).show()
                                })
                            }
                        }
                    }
                    if(repository != null && jsProviders.isNotEmpty()) {
                        Text("ISOLATED QUICKJS PROVIDER PERMISSIONS",color=HubCyan,fontSize=9.sp,fontWeight=FontWeight.Bold,
                            modifier=Modifier.padding(top=9.dp))
                        jsProviders.forEach { child ->
                            val allowed=RepositoryTrustStore.isAllowed(context,repository.url,child.id)
                            Row(verticalAlignment=Alignment.CenterVertically,modifier=Modifier.fillMaxWidth()) {
                                Column(Modifier.weight(1f).padding(end=8.dp)) {
                                    Text(child.name,color=fg,fontSize=10.sp,fontWeight=FontWeight.SemiBold)
                                    Text("v${child.version} • ${child.categories.joinToString { it.name }} • isolated JS",
                                        color=Color.LightGray,fontSize=9.sp)
                                }
                                Switch(checked=allowed,enabled=item.optBoolean("trust_unverified",false),onCheckedChange={permit->
                                    RepositoryTrustStore.setAllowed(context,RepoIndexAdapter(repository),child.id,permit)
                                    refreshTick++
                                    Toast.makeText(context,
                                        if(permit) "${child.name} allowed in isolated QuickJS" else "${child.name} disabled",
                                        Toast.LENGTH_SHORT).show()
                                })
                            }
                        }
                    }
                    val h=UniversalProviderEngine.health(sourceUrl)
                    val successRate=if(h.total>0) (h.ok*100)/h.total else 0
                    val lastCheck=if(h.checkedAt>0) java.text.SimpleDateFormat("dd MMM, HH:mm",java.util.Locale.getDefault()).format(java.util.Date(h.checkedAt)) else "not checked"
                    Text("Priority #${i+1} • ${h.status} • ${h.latencyMs?.let{"${it}ms"}?:"—"} • $successRate% success",color=HubCyan,fontSize=10.sp,modifier=Modifier.padding(top=5.dp))
                    Text("Last check: $lastCheck • ${h.ok}/${h.total} successful",color=Color.LightGray,fontSize=9.sp)
                    Row(horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick={selected=item}){Text("View")}
                        TextButton(enabled=!isSyncing&&!safe,onClick={
                            syncingUrls=syncingUrls+sourceUrl
                            scope.launch {
                                val before=linkedProviders.maxByOrNull{it.version}?.version?:"—"
                                val result=withContext(Dispatchers.IO){runCatching{
                                    if(repositoryPresent||item.optString("category").equals("REPOSITORY",true))
                                        ExtensionEngine.refreshRepository(sourceUrl)
                                    else ExtensionEngine.install(sourceUrl)
                                }}
                                result.onSuccess{installed->
                                    val active=ExtensionEngine.state().providers.filter{(it.url==sourceUrl||it.repositoryUrl==sourceUrl)&&it.format==ExtensionEngine.Format.MANIFEST}
                                    if(item.optBoolean("enabled",false)&&!repositoryPresent) active.filter{it.repositoryUrl==null}
                                        .forEach{ExtensionEngine.setProviderEnabled(it.id,true)}
                                    if(repositoryPresent && item.optBoolean("trust_unverified",false) && repository!=null)
                                        RepositoryTrustStore.restore(context,RepoIndexAdapter(repository))
                                    if(active.isNotEmpty()) {
                                        sources=sources.toMutableList().also{it[i].put("category","MANIFEST")}
                                        persist()
                                    }
                                    val after=active.maxByOrNull{it.version}?.version?:"—"
                                    val apertureCount=ExtensionEngine.state().providers.count{it.repositoryUrl==sourceUrl&&it.format==ExtensionEngine.Format.JS_QUARANTINED&&it.repoEntry?.optString("ecosystem").equals("aperture",true)}
                                    Toast.makeText(context,"Refreshed • v$before → v$after • ${active.size} manifest provider(s) • $apertureCount Aperture addon(s) quarantined",Toast.LENGTH_LONG).show()
                                }.onFailure{failure->
                                    ExtensionEngine.recordFailure(sourceUrl,failure)
                                    Toast.makeText(context,"Refresh failed: ${failure.message?:failure.javaClass.simpleName}",Toast.LENGTH_LONG).show()
                                }
                                syncingUrls=syncingUrls-sourceUrl
                                refresh()
                            }
                        }){Text(if(isSyncing)"Syncing…" else "Refresh")}
                        TextButton(enabled=i>0,onClick={
                            sources=sources.toMutableList().also{val v=it.removeAt(i);it.add(i-1,v)}
                            linkedProviders.forEach{ExtensionEngine.reorder(it.id,(it.priority-1).coerceAtLeast(0))}
                            persist()
                        }){Icon(Icons.Default.ArrowUpward,null);Text("Up")}
                        TextButton(enabled=i<sources.lastIndex,onClick={
                            sources=sources.toMutableList().also{val v=it.removeAt(i);it.add(i+1,v)}
                            linkedProviders.forEach{ExtensionEngine.reorder(it.id,it.priority+1)}
                            persist()
                        }){Icon(Icons.Default.ArrowDownward,null);Text("Down")}
                        TextButton(onClick={
                            sources=sources.toMutableList().also{it.removeAt(i)};persist()
                            if(repositoryPresent||linkedProviders.any{it.repositoryUrl==sourceUrl})ExtensionEngine.removeRepository(sourceUrl)
                            else ExtensionEngine.removeProvidersByUrl(sourceUrl)
                            refresh()
                        }){Text("Remove",color=HubCoral)}
                    }
                }
            }
            item {
                Column(Modifier.fillMaxWidth().background(HubSurface,RoundedCornerShape(16.dp)).padding(13.dp),verticalArrangement=Arrangement.spacedBy(7.dp)) {
                    Text("CUSTOM REST PROVIDER",color=HubCyan,fontSize=10.sp,fontWeight=FontWeight.Bold)
                    OutlinedTextField(restName,{restName=it},label={Text("Provider name")},singleLine=true,modifier=Modifier.fillMaxWidth())
                    OutlinedTextField(restBase,{restBase=it},label={Text("Base URL (HTTPS recommended)")},singleLine=true,modifier=Modifier.fillMaxWidth())
                    OutlinedTextField(restCatalog,{restCatalog=it},label={Text("Catalog endpoint path")},singleLine=true,modifier=Modifier.fillMaxWidth())
                    OutlinedTextField(restSearch,{restSearch=it},label={Text("Search endpoint path")},singleLine=true,modifier=Modifier.fillMaxWidth())
                    OutlinedTextField(restMeta,{restMeta=it},label={Text("Metadata endpoint path")},singleLine=true,modifier=Modifier.fillMaxWidth())
                    OutlinedTextField(restStreams,{restStreams=it},label={Text("Streams endpoint path")},singleLine=true,modifier=Modifier.fillMaxWidth())
                    OutlinedTextField(restItemsPath,{restItemsPath=it},label={Text("Items JSON path (e.g. data.items)")},singleLine=true,modifier=Modifier.fillMaxWidth())
                    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(restIdField,{restIdField=it},label={Text("ID field")},modifier=Modifier.weight(1f),singleLine=true)
                        OutlinedTextField(restTitleField,{restTitleField=it},label={Text("Title field")},modifier=Modifier.weight(1f),singleLine=true)
                    }
                    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(restPosterField,{restPosterField=it},label={Text("Poster field")},modifier=Modifier.weight(1f),singleLine=true)
                        OutlinedTextField(restStreamField,{restStreamField=it},label={Text("Stream URL field")},modifier=Modifier.weight(1f),singleLine=true)
                    }
                    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(restTypeField,{restTypeField=it},label={Text("Type field")},modifier=Modifier.weight(1f),singleLine=true)
                        OutlinedTextField(restYearField,{restYearField=it},label={Text("Year field")},modifier=Modifier.weight(1f),singleLine=true)
                    }
                    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(restRatingField,{restRatingField=it},label={Text("Rating field")},modifier=Modifier.weight(1f),singleLine=true)
                        OutlinedTextField(restGenreField,{restGenreField=it},label={Text("Genre field")},modifier=Modifier.weight(1f),singleLine=true)
                    }
                    Text("Authentication",color=fg,fontSize=11.sp,fontWeight=FontWeight.SemiBold)
                    Row(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                        listOf("NONE","BEARER","API_KEY_QUERY","API_KEY_HEADER").forEach { mode ->
                            FilterChip(restAuthMode==mode,{restAuthMode=mode;restAuthName=if(mode=="API_KEY_QUERY")"api_key" else if(mode=="API_KEY_HEADER")"X-API-Key" else "Authorization"},label={Text(mode.replace("_"," "),fontSize=8.sp)})
                        }
                    }
                    OutlinedTextField(restAuthName,{restAuthName=it},label={Text("Auth header / query parameter name")},singleLine=true,modifier=Modifier.fillMaxWidth())
                    OutlinedTextField(restSecret,{restSecret=it},label={Text("API secret (encrypted on device)")},singleLine=true,
                        visualTransformation=if(showRestSecret) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon={IconButton(onClick={showRestSecret=!showRestSecret}){Icon(if(showRestSecret)Icons.Default.VisibilityOff else Icons.Default.Visibility,contentDescription=if(showRestSecret)"Hide secret" else "Show secret")}},
                        modifier=Modifier.fillMaxWidth())
                    OutlinedTextField(restHeaders,{restHeaders=it},label={Text("Custom headers JSON")},singleLine=true,modifier=Modifier.fillMaxWidth())
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(enabled=restBase.isNotBlank()&&!restBusy,onClick={
                            restBusy=true;restMessage=null
                            val cfg=currentRestConfig()
                            scope.launch {
                                val result=withContext(Dispatchers.IO){runCatching{
                                    ExtensionRestRuntime.save(context,cfg,restSecret,profile)
                                    ExtensionRestRuntime.test(context,cfg,profile)
                                }}
                                restMessage=result.getOrElse{"Test failed • ${it.message}"}
                                restConfigs=ExtensionRestRuntime.configs(context,profile);restBusy=false;refreshTick++
                            }
                        },modifier=Modifier.weight(1f)){Text(if(restBusy)"Testing…" else "Save & Test")}
                        OutlinedButton(onClick={restName="";restBase="";restSecret="";restMessage=null},modifier=Modifier.weight(1f)){Text("Clear")}
                    }
                    restMessage?.let{Text(it,color=if(it.startsWith("Connected"))HubCyan else HubCoral,fontSize=10.sp)}
                    restConfigs.forEach { cfg ->
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(cfg.name,color=fg,fontSize=11.sp,fontWeight=FontWeight.SemiBold)
                                Text(cfg.baseUrl,color=Color.LightGray,fontSize=9.sp,maxLines=1)
                            }
                            Switch(cfg.enabled,onCheckedChange={enabled->
                                ExtensionRestRuntime.save(context,cfg.copy(enabled=enabled),"",profile)
                                restConfigs=ExtensionRestRuntime.configs(context,profile)
                            })
                            TextButton(onClick={
                                scope.launch {
                                    val result=withContext(Dispatchers.IO){runCatching{ExtensionRestRuntime.getCatalog(context,cfg,profile=profile).take(5)}}
                                    restMessage=result.fold({"Loaded ${it.size} normalized item(s)"},{"Catalog failed • ${it.message}"})
                                }
                            }){Text("Preview")}
                            TextButton(onClick={ExtensionRestRuntime.remove(context,cfg.id,profile);restConfigs=ExtensionRestRuntime.configs(context,profile)}){Text("Remove",color=HubCoral)}
                        }
                    }
                }
            }
            item {
                Column(Modifier.fillMaxWidth().background(HubSurface,RoundedCornerShape(16.dp)).padding(13.dp)) {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)){Text("Safe Mode",color=fg,fontWeight=FontWeight.SemiBold);Text("Temporarily blocks external provider requests",color=Color.LightGray,fontSize=10.sp)}
                        Switch(safe,onCheckedChange = {safe=it;prefs.edit().putBoolean("addons_safe_mode",it).apply();ExtensionEngine.setSafeMode(it)})
                    }
                    Text("Remote executable packages remain quarantined. Network requests use an 8-second timeout and reject private/local hosts.",color=Color.LightGray,fontSize=10.sp)
                }
            }
            item {
                Column(Modifier.fillMaxWidth().background(HubSurface,RoundedCornerShape(16.dp)).padding(13.dp)) {
                    Text("TRACKING & PRIVACY",color=HubCyan,fontSize=10.sp,fontWeight=FontWeight.Bold)
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Local provider diagnostics",color=fg,fontSize=12.sp,fontWeight=FontWeight.SemiBold)
                            Text("Health, latency and errors stay on this device; no analytics are uploaded.",color=Color.LightGray,fontSize=10.sp)
                        }
                        Switch(tracking,onCheckedChange={tracking=it;prefs.edit().putBoolean("addons_tracking_enabled",it).apply();UniversalProviderEngine.setDiagnosticsEnabled(it)})
                    }
                    TextButton(onClick={UniversalProviderEngine.clearDiagnostics();refreshTick++}){Text("Clear local diagnostics",color=HubCoral)}
                }
            }
            item { Text("API MANAGER",color=HubCyan,fontSize=10.sp,fontWeight=FontWeight.Bold);ApiManagerSection(fg) }
            item {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text("REQUEST DIAGNOSTICS",color=HubCyan,fontSize=10.sp,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
                    TextButton(onClick={
                        val text=UniversalProviderEngine.diagnostics().joinToString("\n") { "${it.level} • ${it.provider} • ${it.reason}" }
                        val cm=context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                        cm?.setPrimaryClip(android.content.ClipData.newPlainText("SMflix diagnostics",text))
                        Toast.makeText(context,"Sanitized diagnostics copied",Toast.LENGTH_SHORT).show()
                    }){Text("Copy")}
                }
                Row(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                    listOf("All","ERROR","SUCCESS","WARN").forEach{f->FilterChip(logFilter==f,{logFilter=f},label={Text(f,fontSize=8.sp)})}
                }
                UniversalProviderEngine.diagnostics().filter{logFilter=="All"||it.level==logFilter}.take(100).forEach{d->
                    Text("${d.level} • ${d.provider} • ${d.reason}",color=if(d.level=="ERROR")HubCoral else Color.LightGray,fontSize=9.sp,modifier=Modifier.padding(vertical=2.dp))
                }
                Text("Active profile: $profile • 100-entry diagnostic cap • refreshed $refreshTick • last backup: ${if(lastBackup>0) java.util.Date(lastBackup).toString() else "never"}",color=Color.Gray,fontSize=9.sp)
            }
        }
    }
    selected?.let { item ->
        AlertDialog(onDismissRequest={selected=null},title={Text(item.optString("name"))},
            text={Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
                Text("Source: "+item.optString("url"),fontSize=10.sp)
                val linked=ExtensionEngine.state().providers.filter{it.url==item.optString("url")||it.repositoryUrl==item.optString("url")}
                Text("Installed providers:",fontSize=11.sp,fontWeight=FontWeight.Bold)
                val repo=ExtensionEngine.state().repositories.firstOrNull{it.url==item.optString("url")}
                if(repo!=null) Text("Repository v${repo.version} • ${repo.packageCount} indexed package(s)",fontSize=10.sp)
                if(linked.isEmpty()) Text("No active manifest provider is linked yet.",fontSize=10.sp)
                linked.forEach{p->
                    Text("${p.name} • v${p.version} • ${p.categories.joinToString()} • ${p.format} • ${p.health}",fontSize=10.sp)
                    p.manifest?.let { manifest ->
                        TextButton(onClick={
                            val cm=context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                            cm?.setPrimaryClip(android.content.ClipData.newPlainText("Provider manifest",manifest.toString(2)))
                            Toast.makeText(context,"Manifest JSON copied",Toast.LENGTH_SHORT).show()
                        }){Text("Copy manifest JSON")}
                    }
                    p.repoEntry?.let { entry ->
                        TextButton(onClick={
                            val cm=context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                            cm?.setPrimaryClip(android.content.ClipData.newPlainText("Repository entry",entry.toString(2)))
                            Toast.makeText(context,"Repository entry copied",Toast.LENGTH_SHORT).show()
                        }){Text("Copy repository entry")}
                    }
                }
                Text("Status: "+UniversalProviderEngine.health(item.optString("url")).status,fontSize=11.sp)
                Text("Declarative JSON manifests are supported. Remote executable JS/package code remains quarantined.",fontSize=10.sp,color=HubCoral)
                TextButton(onClick={
                    val cm=context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                    cm?.setPrimaryClip(android.content.ClipData.newPlainText("Source metadata",item.toString(2)))
                    Toast.makeText(context,"Source metadata copied",Toast.LENGTH_SHORT).show()
                }){Text("Copy source metadata")}
            }},
            confirmButton={TextButton(onClick={selected=null}){Text("Close")}})
    }
}

internal fun mergeDefaultApertureSources(existing:List<JSONObject>):List<JSONObject> {
    val defaults=listOf(
        JSONObject()
            .put("name","Aperture • Movies & Series (quarantined)")
            .put("url","https://raw.githubusercontent.com/Ayush9942/Aperture-addons-/main/repo-movies.json")
            .put("enabled",false)
            .put("trust_unverified",false)
            .put("category","REPOSITORY"),
        JSONObject()
            .put("name","Aperture • Anime (quarantined)")
            .put("url","https://raw.githubusercontent.com/Ayush9942/Aperture-addons-/main/repo-anime.json")
            .put("enabled",false)
            .put("trust_unverified",false)
            .put("category","REPOSITORY")
    )
    val known=existing.map{it.opt("url")?.toString().orEmpty()}.toSet()
    return existing+defaults.filterNot{it.opt("url")?.toString().orEmpty() in known}
}

private fun loadHubSources(prefs:android.content.SharedPreferences,key:String):List<JSONObject> = runCatching {
    val a=JSONArray(prefs.getString(key,"[]"))
    val existing=(0 until a.length()).mapNotNull{a.optJSONObject(it)?.let{v->JSONObject(v.toString())}}
    val merged=mergeDefaultApertureSources(existing)
    if(merged.size!=existing.size) prefs.edit().putString(key,JSONArray().apply{merged.forEach{put(it)}}.toString()).apply()
    merged
}.getOrDefault(emptyList())
