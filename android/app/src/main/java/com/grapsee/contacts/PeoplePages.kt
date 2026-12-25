package com.grapsee.contacts

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject

/** Local labels hold private Grapsee IDs only. Device pins and search recents are session-only. */
internal class PeopleMetadata(context: Context) {
    private val prefs=context.getSharedPreferences("contacts-people-v1",Context.MODE_PRIVATE)
    var labels by mutableStateOf(readLabels())
        private set
    private var localPins by mutableStateOf(readPins())
    private var devicePins by mutableStateOf(emptyList<String>())
    var recent by mutableStateOf(emptyList<String>())
        private set
    private fun readPins()=runCatching {
        val a=JSONArray(prefs.getString("pins","[]"));(0 until a.length()).map{a.getString(it)}.distinct().take(6)
    }.getOrDefault(emptyList())
    private fun readLabels():Map<String,Set<String>> = runCatching {
        val o=JSONObject(prefs.getString("labels","{}"));o.keys().asSequence().take(200).associateWith { title ->
            val a=o.getJSONArray(title);(0 until a.length()).map{a.getString(it)}.toSet()
        }
    }.getOrDefault(emptyMap())
    fun localGroups(id:String):Set<String> = labels.filterValues{id in it}.keys
    fun groups(entry:Entry):Set<String> = entry.system?.groups ?: localGroups(entry.person.id)
    fun pins(device:Boolean)=if(device)devicePins else localPins
    fun setPins(device:Boolean,ids:List<String>){
        val next=ids.distinct().take(6)
        if(device)devicePins=next else{localPins=next;prefs.edit().putString("pins",JSONArray(next).toString()).apply()}
    }
    fun rememberQuery(value:String){
        val q=value.trim().take(200)
        if(q.isNotBlank())recent=(listOf(q)+recent.filterNot{it.equals(q,true)}).take(8)
    }
    fun forgetQuery(value:String){recent=recent.filterNot{it==value}}
    fun clearQueries(){recent=emptyList()}
    fun validLabel(title:String,old:String?=null):Boolean {
        val name=title.trim();return name.isNotBlank()&&name.length<=80&&name.lowercase() !in setOf("all","favorites","unlabeled","unlabeled contacts")&&
            labels.keys.none{it!=old&&it.equals(name,true)}&&(old!=null||labels.size<200)
    }
    fun saveLabel(old:String?,title:String,members:Set<String>){
        if(!validLabel(title,old))return
        labels=(if(old!=null)labels-old else labels)+(title.trim() to members);saveLabels()
    }
    fun removeLabel(name:String){labels=labels-name;saveLabels()}
    fun forgetPrivateIds(ids:Set<String>){labels=labels.mapValues{(_,members)->members-ids};saveLabels();setPins(false,localPins.filterNot{it in ids})}
    private fun saveLabels(){
        val o=JSONObject();labels.forEach{(k,v)->o.put(k,JSONArray(v.toList()))};prefs.edit().putString("labels",o.toString()).apply()
    }
}
@Composable internal fun rememberPeopleMetadata():PeopleMetadata{
    val app=LocalContext.current.applicationContext
    return remember(app){PeopleMetadata(app)}
}
private val gold=Color(0xffdfaa3f)
internal fun filterPeople(entries:List<Entry>,query:String,mode:String,groups:(Entry)->Set<String>):List<Entry>{
    val q=query.trim()
    fun match(value:String,phone:Boolean=false):Boolean {
        if(q.isBlank())return true
        return Directory.visible(listOf(if(phone)Contact(name="",phone=value)else Contact(name=value)),q).isNotEmpty()
    }
    val found=entries.filter{e->
        val c=e.person
        val phone={e.phones.any{match(it,true)}}
        val all={match(c.name)||e.emails.any{match(it)}||match(c.organization)||match(c.title)||match(c.department)||phone()||match(c.note)||groups(e).any{match(it)}}
        when(mode){"Phone"->phone();"Email"->e.emails.any{match(it)};"Company"->match(c.organization)||match(c.title)||match(c.department);"Notes"->match(c.note);"Favorites"->c.favorite&&all();else->all()}
    }
    val rank=Directory.visible(found.map{it.person},"").mapIndexed{i,c->c.id to i}.toMap()
    return found.sortedBy{rank[it.person.id]?:Int.MAX_VALUE}
}
@Composable private fun H(text:String,p:HomeColors,modifier:Modifier=Modifier){Text(text,modifier,color=p.muted,fontSize=12.sp,fontWeight=FontWeight.Medium)}
@Composable private fun Card(p:HomeColors,modifier:Modifier=Modifier,content:@Composable ColumnScope.()->Unit){
    Column(modifier.fillMaxWidth().shadow(2.dp,RoundedCornerShape(11.dp)).clip(RoundedCornerShape(11.dp)).background(p.row).border(1.dp,p.rule,RoundedCornerShape(11.dp)),content=content)
}
@Composable private fun Chip(text:String,selected:Boolean,p:HomeColors,click:()->Unit){
    Box(Modifier.heightIn(min=29.dp).clip(RoundedCornerShape(19.dp)).background(if(selected)p.pill else p.header)
        .then(if(selected)Modifier else Modifier.border(1.dp,p.rule,RoundedCornerShape(19.dp))).clickable(onClick=click).padding(horizontal=12.dp,vertical=6.dp),contentAlignment=Alignment.Center){
        Text(text,color=if(selected)p.cobalt else p.ink,fontSize=12.sp,fontWeight=if(selected)FontWeight.Medium else FontWeight.Normal)
    }
}
@Composable private fun Input(value:String,change:(String)->Unit,placeholder:String,p:HomeColors,modifier:Modifier=Modifier,
    autofocus:Boolean=false,onDone:()->Unit={},voice:VoiceControl?=null,filters:(()->Unit)?=null){
    val focus=remember{FocusRequester()};val manager=LocalFocusManager.current
    LaunchedEffect(autofocus){if(autofocus)focus.requestFocus()}
    Row(modifier.heightIn(min=39.dp).shadow(1.dp,RoundedCornerShape(9.dp)).clip(RoundedCornerShape(9.dp)).background(p.row)
        .border(1.dp,p.rule,RoundedCornerShape(9.dp)).padding(start=12.dp,end=3.dp),verticalAlignment=Alignment.CenterVertically){
        Glyph("search",p.muted,20);Spacer(Modifier.width(8.dp))
        BasicTextField(value,change,singleLine=true,textStyle=TextStyle(color=p.ink,fontSize=14.sp),cursorBrush=SolidColor(p.cobalt),
            modifier=Modifier.weight(1f).focusRequester(focus).testTag("contact-search").semantics{contentDescription=placeholder},
            keyboardOptions=KeyboardOptions(imeAction=ImeAction.Search),keyboardActions=KeyboardActions(onSearch={onDone();manager.clearFocus()}),
            decorationBox={inner->Box{if(value.isBlank())Text(placeholder,color=p.muted,fontSize=14.sp,maxLines=1,overflow=TextOverflow.Ellipsis);inner()}})
        if(value.isNotEmpty())Box(Modifier.size(32.dp).semantics{contentDescription="Clear search"}.clickable{change("")},contentAlignment=Alignment.Center){
            Box(Modifier.size(16.dp).clip(CircleShape).background(p.muted.copy(alpha=.7f)),contentAlignment=Alignment.Center){Glyph("close",p.row,12)}}
        if(voice!=null)IconTap("mic",if(voice.listening)"Stop voice search"else"Voice search",p.muted,action=voice.startOrStop)
        if(filters!=null)IconTap("sliders","Search filters",p.muted,action=filters)
    }
}
@Composable private fun PersonRow(e:Entry,p:HomeColors,labels:Set<String>,query:String,search:Boolean,star:Boolean,
    open:(Entry)->Unit,communicate:(Entry,Boolean)->Unit,suffix:String?){
    val c=e.person
    Row(Modifier.fillMaxWidth().heightIn(min=if(search)66.dp else 47.dp).padding(horizontal=10.dp,vertical=7.dp),verticalAlignment=Alignment.CenterVertically){
        Row(Modifier.weight(1f).clickable{open(e)},verticalAlignment=Alignment.CenterVertically){
            Box{
                HomeAvatar(e,p,if(search)40 else 34)
                if(search&&c.favorite)Box(Modifier.align(Alignment.BottomEnd).size(14.dp).clip(CircleShape).background(p.row),contentAlignment=Alignment.Center){Glyph("star-fill",gold,12)}
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)){
                Row(verticalAlignment=Alignment.CenterVertically){
                    val index=if(query.isNotBlank())c.name.indexOf(query.trim(),ignoreCase=true)else -1
                    val title=buildAnnotatedString{
                        if(index<0)append(c.name)else{append(c.name.substring(0,index));withStyle(SpanStyle(background=p.pill)){append(c.name.substring(index,index+query.trim().length))};append(c.name.substring(index+query.trim().length))}
                    }
                    Text(title,color=p.ink,fontSize=14.sp,fontWeight=FontWeight.SemiBold,modifier=Modifier.weight(1f,fill=false),maxLines=2,overflow=TextOverflow.Ellipsis)
                    if(star&&c.favorite){Spacer(Modifier.width(4.dp));Glyph("star-fill",gold,13)}
                }
                val number=if(suffix!=null)suffix else c.phone
                val info=(labels.sorted()+listOf(c.organization)).filter{it.isNotBlank()}.distinct().joinToString(" • ")
                if(search){
                    Text(number.ifBlank{c.email.ifBlank{"No phone number"}},color=p.muted,fontSize=12.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                    if(info.isNotBlank())Text(info,color=p.muted,fontSize=12.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                }else Text(listOf(number,info).filter{it.isNotBlank()}.joinToString(" • ").ifBlank{c.email.ifBlank{"Contact"}},color=p.muted,fontSize=12.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
            }
        }
        val valid=e.phones.any{Contact(phone=it).dialDigits()!=null}
        IconTap("phone","Dial "+c.name,p.ink,enabled=valid){communicate(e,false)}
        IconTap("message","Message "+c.name,p.ink,enabled=valid){communicate(e,true)}
    }
}
private fun LazyListScope.Rows(entries:List<Entry>,p:HomeColors,metadata:PeopleMetadata,query:String="",search:Boolean=false,star:Boolean=false,
    open:(Entry)->Unit,communicate:(Entry,Boolean)->Unit){
    val suffixes=Directory.listPhoneSuffixes(entries.map{it.person})
    if(entries.isEmpty())item{Card(p,Modifier.padding(horizontal=15.dp)){Text("No contacts to show",Modifier.padding(16.dp),color=p.muted,fontSize=14.sp)}}
    itemsIndexed(entries,key={_,e->"people:"+e.person.id}){i,e->
        val top=if(i==0)11.dp else 0.dp;val bottom=if(i==entries.lastIndex)11.dp else 0.dp
        val shape=RoundedCornerShape(topStart=top,topEnd=top,bottomStart=bottom,bottomEnd=bottom)
        Column(Modifier.padding(horizontal=15.dp).fillMaxWidth().clip(shape).background(p.row).border(1.dp,p.rule,shape)){
            PersonRow(e,p,metadata.groups(e),query,search,star,open,communicate,suffixes[e.person.id])
        }
    }
}
@Composable internal fun PeopleSearchPage(entries:List<Entry>,p:HomeColors,query:String,onQueryChange:(String)->Unit,onBack:()->Unit,
    open:(Entry)->Unit,communicate:(Entry,Boolean)->Unit,voice:VoiceControl,metadata:PeopleMetadata){
    var mode by rememberSaveable{mutableStateOf("All")};var reverse by rememberSaveable{mutableStateOf(false)};var filter by remember{mutableStateOf(false)}
    val modes=listOf("All","Phone","Email","Company","Notes","Favorites")
    val found=filterPeople(entries,query,mode,metadata::groups).let{if(reverse)it.reversed()else it}
    val labeled=if(query.isBlank())emptyList()else found.flatMap{e->metadata.groups(e).sorted().map{it to e}}
    fun select(e:Entry){metadata.rememberQuery(query);open(e)}
    BackHandler{onBack()}
    Column(Modifier.fillMaxSize().background(p.canvas)){
        Spacer(Modifier.height(21.dp))
        Row(Modifier.padding(end=15.dp).fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            IconTap("back","Back",p.ink,action=onBack)
            Input(query,onQueryChange,"Search contacts",p,Modifier.weight(1f),true,{metadata.rememberQuery(query)},voice,{filter=true})
        }
        Spacer(Modifier.height(15.dp))
        LazyRow(contentPadding=PaddingValues(horizontal=15.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
            items(modes){title->Chip(if(title=="Favorites")"★ Favorites"else title,mode==title,p){mode=title}}
        }
        Spacer(Modifier.height(15.dp));HorizontalDivider(color=p.rule)
        LazyColumn(Modifier.weight(1f).testTag("contact-search-results"),contentPadding=PaddingValues(top=16.dp,bottom=16.dp)){
            item{
                Row(Modifier.fillMaxWidth().padding(horizontal=15.dp),verticalAlignment=Alignment.CenterVertically){
                    H("RECENT SEARCHES",p,Modifier.weight(1f));if(metadata.recent.isNotEmpty())Text("Clear",fontSize=12.sp,color=p.cobalt,modifier=Modifier.clickable{metadata.clearQueries()}.padding(5.dp))
                }
                Spacer(Modifier.height(8.dp))
                if(metadata.recent.isEmpty())Text("Your recent searches appear here for this session.",Modifier.padding(horizontal=15.dp,vertical=5.dp),fontSize=12.sp,color=p.muted)
                else LazyRow(contentPadding=PaddingValues(horizontal=15.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    items(metadata.recent){recent->
                        Row(Modifier.clip(RoundedCornerShape(20.dp)).border(1.dp,p.rule,RoundedCornerShape(20.dp)).padding(start=11.dp),verticalAlignment=Alignment.CenterVertically){
                            Text(recent,color=p.ink,fontSize=12.sp,modifier=Modifier.widthIn(max=150.dp).clickable{onQueryChange(recent)}.padding(vertical=7.dp),maxLines=1,overflow=TextOverflow.Ellipsis)
                            Box(Modifier.size(32.dp).semantics{contentDescription="Remove recent search"}.clickable{metadata.forgetQuery(recent)},contentAlignment=Alignment.Center){Glyph("close",p.muted,13)}
                        }
                    }
                }
                Spacer(Modifier.height(19.dp));H("MATCHING CONTACTS (${found.size})",p,Modifier.padding(horizontal=15.dp));Spacer(Modifier.height(8.dp))
            }
            Rows(found,p,metadata,query,search=true,open=::select,communicate={e,m->metadata.rememberQuery(query);communicate(e,m)})
            if(labeled.isNotEmpty()){
                item{Spacer(Modifier.height(18.dp));H("RESULTS FROM LABELS",p,Modifier.padding(horizontal=15.dp));Spacer(Modifier.height(8.dp))}
                items(labeled,key={it.first+":"+it.second.person.id}){(label,e)->
                    Card(p,Modifier.padding(horizontal=15.dp,vertical=1.dp)){
                        Row(Modifier.fillMaxWidth().clickable{select(e)}.padding(12.dp),verticalAlignment=Alignment.CenterVertically){
                            Glyph("tag",p.muted,18);Spacer(Modifier.width(10.dp));Text("$label > ${e.person.name}",fontSize=14.sp,fontWeight=FontWeight.Medium,color=p.ink,modifier=Modifier.weight(1f))
                            Text("1 match",fontSize=12.sp,color=p.muted);Spacer(Modifier.width(6.dp));Glyph("chevron",p.muted,15)
                        }
                    }
                }
            }
        }
    }
    if(filter)TactileSheet("Search filters",p,{filter=false}){
        modes.forEach{title->SheetRow("search",title,if(mode==title)"Selected"else"Search this field",p){mode=title;filter=false}}
        SheetRow("sliders",if(reverse)"Sort A–Z"else"Sort Z–A","Change the name order",p){reverse=!reverse;filter=false}
    }
}
@Composable internal fun PeopleFavoritesPage(entries:List<Entry>,p:HomeColors,isDevice:Boolean,onBack:()->Unit,open:(Entry)->Unit,
    communicate:(Entry,Boolean)->Unit,add:()->Unit,favorite:(Entry,Boolean)->Unit,metadata:PeopleMetadata,myCard:Entry?=null){
    var query by rememberSaveable{mutableStateOf("")};var mode by rememberSaveable{mutableStateOf("All Favorites")};var reverse by rememberSaveable{mutableStateOf(false)}
    var sheet by remember{mutableStateOf("")};var chooser by remember{mutableStateOf("")}
    val favorites=filterPeople(entries,"","Favorites",metadata::groups)
    val pins=metadata.pins(isDevice).mapNotNull{id->favorites.find{it.person.id==id}}
    val labels=(listOf("VIP","Family","Work")+favorites.flatMap{metadata.groups(it)}.sorted()).distinct()
    val chips=listOf("All Favorites" to favorites.size,"Speed Dial" to pins.size)+labels.map{title->title to favorites.count{title in metadata.groups(it)}}
    val found=filterPeople(favorites,query,"All",metadata::groups).filter{e->when(mode){"All Favorites"->true;"Speed Dial"->e in pins;else->mode in metadata.groups(e)}}.let{if(reverse)it.reversed()else it}
    BackHandler{onBack()}
    LazyColumn(Modifier.fillMaxSize().background(p.canvas),contentPadding=PaddingValues(bottom=12.dp)){
        item{
            Spacer(Modifier.height(24.dp))
            Row(Modifier.padding(horizontal=15.dp).fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                if(myCard!=null)HomeAvatar(myCard,p,31)else Box(Modifier.size(31.dp).clip(CircleShape).background(p.pill),contentAlignment=Alignment.Center){Glyph("person",p.cobalt,22)}
                Spacer(Modifier.width(10.dp));Column(Modifier.weight(1f)){Text("Favorites",fontSize=20.sp,fontWeight=FontWeight.SemiBold,color=p.ink);Text("${favorites.size} starred contacts",fontSize=12.sp,color=p.muted)}
                IconTap("plus","Add favorites",p.ink){sheet="add";chooser=""};IconTap("reorder","Manage speed dial",p.ink){sheet="pins";chooser=""}
            }
            Spacer(Modifier.height(13.dp));Input(query,{query=it},"Search favorites...",p,Modifier.fillMaxWidth().padding(horizontal=15.dp),filters={sheet="filter"})
            Spacer(Modifier.height(15.dp))
            LazyRow(contentPadding=PaddingValues(horizontal=15.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){items(chips){(title,count)->Chip("$title ($count)",mode==title,p){mode=title}}}
            Spacer(Modifier.height(17.dp));Row(Modifier.padding(horizontal=15.dp),verticalAlignment=Alignment.CenterVertically){H("PINNED SPEED DIAL (${pins.size})",p);Spacer(Modifier.width(5.dp));Glyph("star-fill",gold,14)}
            Spacer(Modifier.height(8.dp))
            if(pins.isEmpty())Text("Choose up to six favorites to pin.",Modifier.fillMaxWidth().padding(horizontal=15.dp).clickable{sheet="pins";chooser=""}.padding(vertical=8.dp),color=p.cobalt,fontSize=12.sp)
            else LazyRow(contentPadding=PaddingValues(horizontal=15.dp),horizontalArrangement=Arrangement.spacedBy(9.dp)){
                itemsIndexed(pins){i,e->
                    Column(Modifier.width(58.dp).clickable{if(e.phones.any{Contact(phone=it).dialDigits()!=null})communicate(e,false)else open(e)},horizontalAlignment=Alignment.CenterHorizontally){
                        Box{HomeAvatar(e,p,49);Box(Modifier.align(Alignment.BottomEnd).size(16.dp).clip(CircleShape).background(p.row),contentAlignment=Alignment.Center){Glyph("star-fill",gold,13)}}
                        Spacer(Modifier.height(4.dp));Text(e.person.name,color=p.ink,fontSize=12.sp,fontWeight=FontWeight.Medium,textAlign=TextAlign.Center,maxLines=2,overflow=TextOverflow.Ellipsis);Text("Speed Dial ${i+1}",fontSize=10.sp,color=p.muted,textAlign=TextAlign.Center)
                    }
                }
            }
            Spacer(Modifier.height(20.dp));H("${mode.uppercase()} (${found.size})",p,Modifier.padding(horizontal=15.dp));Spacer(Modifier.height(8.dp))
        }
        Rows(found,p,metadata,star=true,open=open,communicate=communicate)
    }
    if(sheet.isNotEmpty())TactileSheet(when(sheet){"add"->"Add favorites";"pins"->"Manage speed dial";else->"Favorite filters"},p,{sheet=""}){
        if(sheet=="filter"){
            chips.forEach{(title,count)->SheetRow("star","$title ($count)",if(mode==title)"Selected"else"Show contacts",p){mode=title;sheet=""}}
            SheetRow("sliders",if(reverse)"Sort A–Z"else"Sort Z–A","Change the name order",p){reverse=!reverse;sheet=""}
        }else{
            if(isDevice&&sheet=="add")Text("Device favorites are managed in the system contact editor.",fontSize=12.sp,color=p.muted)
            if(sheet=="pins")Text(if(isDevice)"Pin device contacts for this session only."else"Pin and reorder up to six private favorites.",fontSize=12.sp,color=p.muted)
            if(sheet=="pins")pins.forEachIndexed{i,e->
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    Text("${i+1}. ${e.person.name}",Modifier.weight(1f),fontSize=14.sp,color=p.ink)
                    if(i>0)TextButton(onClick={val ids=pins.map{it.person.id}.toMutableList();val moved=ids.removeAt(i);ids.add(i-1,moved);metadata.setPins(isDevice,ids)}){Text("Up",color=p.cobalt)}
                    TextButton(onClick={metadata.setPins(isDevice,pins.map{it.person.id}.filterNot{it==e.person.id})}){Text("Remove",color=p.cobalt)}
                }
            }
            OutlinedTextField(chooser,{chooser=it},label={Text("Find contact")},singleLine=true,modifier=Modifier.fillMaxWidth())
            val candidates=filterPeople(if(sheet=="pins")favorites.filter{it !in pins}else entries,chooser,"All",metadata::groups)
            candidates.take(40).forEach{e->
                val sub=if(sheet=="pins")"Add speed dial pin"else if(e.person.favorite)"Remove from favorites"else"Add to favorites"
                SheetRow(if(sheet=="pins")"plus"else"star",e.person.name,if(sheet=="pins"&&pins.size>=6)"Remove a pin first"else sub,p){
                    if(sheet=="pins"){if(pins.size<6)metadata.setPins(isDevice,pins.map{it.person.id}+e.person.id)}
                    else{favorite(e,!e.person.favorite);if(isDevice)sheet=""}
                }
            }
            if(candidates.size>40)Text("Search to find more contacts.",color=p.muted,fontSize=12.sp)
            if(sheet=="add")SheetRow("plus","Create a new contact","Add a person to your address book",p){sheet="";add()}
        }
    }
}

@Composable internal fun PeopleGroupsPage(entries:List<Entry>,p:HomeColors,isDevice:Boolean,onBack:()->Unit,
    open:(Entry)->Unit,communicate:(Entry,Boolean)->Unit,onOpenFavorites:()->Unit,metadata:PeopleMetadata){
    var detail by rememberSaveable{mutableStateOf<String?>(null)}
    var search by rememberSaveable{mutableStateOf(false)}
    var query by rememberSaveable{mutableStateOf("")}
    var editing by remember{mutableStateOf(false)}
    var oldTitle by remember{mutableStateOf<String?>(null)}
    var title by remember{mutableStateOf("")}
    var members by remember{mutableStateOf(setOf<String>())}
    var memberQuery by remember{mutableStateOf("")}
    var remove by remember{mutableStateOf(false)}
    var manage by remember{mutableStateOf(false)}
    val featured=listOf("Family","Work","Favorites","Friends")
    val allLabels=if(isDevice)entries.flatMap{metadata.groups(it)}.distinct().sorted()else metadata.labels.keys.sorted()
    fun membersOf(name:String):List<Entry> = when(name){"Favorites"->entries.filter{it.person.favorite};"Unlabeled Contacts"->entries.filter{metadata.groups(it).isEmpty()};else->entries.filter{name in metadata.groups(it)}}
    fun beginEdit(name:String?){
        if(isDevice){manage=true;return}
        oldTitle=name;title=name.orEmpty();members=name?.let { metadata.labels[it] }.orEmpty().intersect(entries.map{it.person.id}.toSet());memberQuery="";editing=true
    }
    fun back(){if(detail!=null){detail=null;query="";search=false}else onBack()}
    BackHandler{back()}
    Column(Modifier.fillMaxSize().background(p.canvas)){
        Spacer(Modifier.height(24.dp))
        Row(Modifier.fillMaxWidth().padding(end=12.dp),verticalAlignment=Alignment.CenterVertically){
            IconTap("back","Back",p.ink,action=::back)
            Column(Modifier.weight(1f)){Text(detail?:"Groups & Labels",fontSize=20.sp,fontWeight=FontWeight.SemiBold,color=p.ink)
                Text(if(detail==null)"${allLabels.size} labels • ${entries.size} contacts"else"${membersOf(detail!!).size} contacts",fontSize=12.sp,color=p.muted)}
            IconTap(if(detail==null)"plus"else"edit",if(detail==null)"Create label"else"Edit label",p.ink,enabled=detail==null||detail?.let {it in allLabels}==true){beginEdit(detail)}
            IconTap("search","Search groups",p.ink){search=!search;if(!search)query=""}
        }
        if(search){Spacer(Modifier.height(8.dp));Input(query,{query=it},if(detail==null)"Search labels"else"Search members",p,Modifier.fillMaxWidth().padding(horizontal=15.dp),true)}
        Spacer(Modifier.height(18.dp))
        if(detail!=null){
            val list=filterPeople(membersOf(detail!!),query,"All",metadata::groups)
            LazyColumn(Modifier.weight(1f),contentPadding=PaddingValues(bottom=16.dp)){
                item{H("MEMBERS (${list.size})",p,Modifier.padding(horizontal=15.dp));Spacer(Modifier.height(8.dp))}
                Rows(list,p,metadata,open=open,communicate=communicate)
            }
        }else LazyColumn(Modifier.weight(1f),contentPadding=PaddingValues(bottom=16.dp)){
            item {
                LazyRow(contentPadding=PaddingValues(horizontal=15.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    item{Chip("Current source",true,p){}}
                    item{Chip(if(isDevice)"Device contacts (${entries.size})"else"Private Grapsee (${entries.size})",false,p){manage=true}}
                }
                Spacer(Modifier.height(18.dp));H("FEATURED GROUPS",p,Modifier.padding(horizontal=15.dp));Spacer(Modifier.height(8.dp))
                featured.chunked(2).forEach{pair->
                    Row(Modifier.fillMaxWidth().padding(horizontal=15.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)){
                        pair.forEach{name->
                            val list=membersOf(name);val icon=when(name){"Family"->"home";"Work"->"briefcase";"Favorites"->"star-fill";else->"school"}
                            Column(Modifier.weight(1f)){
                                Card(p){
                                    Row(Modifier.fillMaxWidth().clickable{if(name=="Favorites")onOpenFavorites()else{detail=name;search=false;query=""}}.padding(9.dp),verticalAlignment=Alignment.CenterVertically){
                                        Box(Modifier.size(28.dp).clip(CircleShape).background(if(name=="Favorites")gold.copy(alpha=.18f)else p.pill),contentAlignment=Alignment.Center){Glyph(icon,if(name=="Favorites")gold else p.cobalt,18)}
                                        Spacer(Modifier.width(7.dp));Column(Modifier.weight(1f)){Text(name,fontSize=14.sp,fontWeight=FontWeight.SemiBold,color=p.ink);Text("${list.size} contacts",fontSize=11.sp,color=p.muted)}
                                        if(list.isNotEmpty())HomeAvatar(list.first(),p,18);Glyph("chevron",p.muted,14)
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }
                val shown=allLabels.filter{it !in featured}.filter{it.contains(query.trim(),true)}+listOf("Unlabeled Contacts").filter{it.contains(query.trim(),true)}
                H("ALL LABELS & LISTS (${shown.size})",p,Modifier.padding(horizontal=15.dp));Spacer(Modifier.height(8.dp))
                Card(p,Modifier.padding(horizontal=15.dp)){
                    shown.forEachIndexed{i,name->
                        Row(Modifier.fillMaxWidth().clickable{detail=name;query="";search=false}.padding(horizontal=13.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically){
                            Glyph("tag",p.ink,20);Spacer(Modifier.width(11.dp));Column(Modifier.weight(1f)){Text(name,fontSize=14.sp,fontWeight=FontWeight.SemiBold,color=p.ink);Text("${membersOf(name).size} ${if(name=="Unlabeled Contacts")"contacts without any label"else"members"}",fontSize=12.sp,color=p.muted)}
                            Text(membersOf(name).size.toString(),fontSize=13.sp,color=p.muted);Spacer(Modifier.width(5.dp));Glyph("chevron",p.muted,16)
                        }
                        if(i<shown.lastIndex)HorizontalDivider(Modifier.padding(start=44.dp),color=p.rule)
                    }
                }
                Spacer(Modifier.height(16.dp));H("ACTIONS",p,Modifier.padding(horizontal=15.dp));Spacer(Modifier.height(8.dp))
                Card(p,Modifier.padding(horizontal=15.dp)){
                    SheetRow("plus","Create New Label",if(isDevice)"Private source only"else"Organize contacts into custom lists",p){beginEdit(null)}
                    SheetRow("settings","Manage Labels & Group Rules",if(isDevice)"Device groups are read-only"else"Rename, remove or assign label members",p){manage=true}
                }
            }
        }
    }
    if(manage)TactileSheet("Manage labels",p,{manage=false}){
        if(isDevice)Text("Device groups are read-only. Switch to your private Grapsee address book to create or edit app labels.",fontSize=14.sp,color=p.muted)
        else{
            SheetRow("plus","New Label","Create a private contact label",p){manage=false;beginEdit(null)}
            allLabels.forEach{name->SheetRow("tag",name,"${membersOf(name).size} members",p){manage=false;beginEdit(name)}}
        }
    }
    if(editing)TactileSheet(if(oldTitle==null)"Create New Label"else"Edit label",p,{editing=false}){
        OutlinedTextField(title,{title=it.take(80)},label={Text("Label name")},singleLine=true,modifier=Modifier.fillMaxWidth())
        Text("Select private contacts",fontSize=13.sp,color=p.muted)
        OutlinedTextField(memberQuery,{memberQuery=it},label={Text("Find contact")},singleLine=true,modifier=Modifier.fillMaxWidth())
        val candidates=filterPeople(entries.filter{it.system==null},memberQuery,"All",metadata::groups)
        candidates.take(40).forEach{e->Row(Modifier.fillMaxWidth().clickable{members=if(e.person.id in members)members-e.person.id else members+e.person.id},verticalAlignment=Alignment.CenterVertically){
            Checkbox(e.person.id in members,{yes->members=if(yes)members+e.person.id else members-e.person.id})
            HomeAvatar(e,p,28);Spacer(Modifier.width(8.dp));Text(e.person.name,color=p.ink,fontSize=14.sp)
        }}
        if(candidates.size>40)Text("Search to find more contacts.",color=p.muted,fontSize=12.sp)
        Button(onClick={metadata.saveLabel(oldTitle,title,members);if(detail==oldTitle&&oldTitle!=null)detail=title.trim();editing=false},enabled=metadata.validLabel(title,oldTitle),modifier=Modifier.fillMaxWidth()){Text("Save label")}
        if(oldTitle!=null)TextButton(onClick={remove=true}){Text("Remove label",color=MaterialTheme.colorScheme.error)}
    }
    if(remove)TactileSheet("Remove label?",p,{remove=false}){
        Text("Only the label will be removed. Contacts stay unchanged.",color=p.ink,fontSize=14.sp)
        Button(onClick={oldTitle?.let{metadata.removeLabel(it)};detail=null;remove=false;editing=false}){Text("Remove label")}
    }
}
