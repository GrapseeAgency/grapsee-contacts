package com.grapsee.contacts

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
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
import java.text.Normalizer
import java.util.Locale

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
    fun groups(entry:Entry):Set<String> = entry.system?.let{if(it.groupsKnown)it.groups else emptySet()} ?: localGroups(entry.person.id)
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
    fun clearDeviceSession(){devicePins=emptyList();clearQueries()}
    /** Keep labels for recoverable trash, but never retain stale speed-dial memberships. */
    fun reconcilePrivate(rows:List<Contact>,trash:List<TrashedContact>){
        val live=rows.mapTo(mutableSetOf()){it.id}
        val recoverable=LocalManagement.activeTrash(trash).mapTo(mutableSetOf()){it.contact.id}
        val valid=live+recoverable
        val nextLabels=labels.mapValues{(_,ids)->ids.intersect(valid)}
        if(nextLabels!=labels){labels=nextLabels;saveLabels()}
        val nextPins=reconcilePinOrder(localPins,rows.filter{it.favorite&&listOf(it.phone,it.secondaryPhone).any{n->Contact(phone=n).dialDigits()!=null}}.mapTo(mutableSetOf()){it.id})
        if(nextPins!=localPins)setPins(false,nextPins)
    }
    fun validLabel(title:String,old:String?=null):Boolean {
        val name=title.trim();val key=labelComparisonKey(name)
        return name.isNotBlank()&&name.length<=80&&key !in setOf("all","favorites","unlabeled","unlabeled contacts")&&
            labels.keys.none{it!=old&&labelComparisonKey(it)==key}&&(old!=null||labels.size<200)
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
internal fun labelComparisonKey(label:String):String=Normalizer.normalize(label.trim(),Normalizer.Form.NFC).lowercase(Locale.ROOT)
internal fun reconcilePinOrder(ids:List<String>,available:Set<String>):List<String> = ids.distinct().filter{it in available}.take(6)
internal fun featuredLabels(actual:List<String>,defaults:List<String>):List<String> =
    (defaults.map{example->actual.firstOrNull{labelComparisonKey(it)==labelComparisonKey(example)}?:example}+actual).distinct()
internal fun peopleTextMatches(value:String,query:String):Boolean = query.isBlank() || Directory.visible(listOf(Contact(id="",name=value)),query).isNotEmpty()
internal const val GROUP_ALL="@all"
internal const val GROUP_FAVORITES="@favorites"
internal const val GROUP_UNLABELED="@unlabeled"
internal const val GROUP_SPEED="@speed"
internal fun groupLabelKey(title:String)="label:"+title
internal fun groupTitle(key:String,allTitle:String="All"):String = when(key){
    GROUP_ALL->allTitle;GROUP_FAVORITES->"Favorites";GROUP_UNLABELED->"Unlabeled Contacts";GROUP_SPEED->"Speed Dial"
    else->key.removePrefix("label:")
}
internal fun groupMembers(entries:List<Entry>,key:String,groups:(Entry)->Set<String>):List<Entry> = when(key){
    GROUP_ALL->entries
    GROUP_FAVORITES->entries.filter{it.person.favorite}
    GROUP_UNLABELED->entries.filter{it.system?.groupsKnown!=false&&groups(it).isEmpty()}
    else->entries.filter{groupTitle(key) in groups(it)}
}
internal data class PersonCue(val suffix:String?=null,val ordinal:String?=null){
    fun hint():String?=suffix?.let{"Phone ends in $it"}?:ordinal
    fun spokenHint():String?=suffix?.let{"Phone ends in "+it.toList().joinToString(" ")}?:ordinal
}
internal fun peopleCues(entries:List<Entry>):Map<String,PersonCue> {
    val suffixes=Directory.listPhoneSuffixes(entries.map{it.person})
    return buildMap {
        entries.groupBy{labelComparisonKey(it.person.name)}.values.filter{it.size>1}.forEach{same->
            val ordered=same.sortedBy{it.person.id}
            val hints=ordered.map{suffixes[it.person.id]}
            val distinct=hints.all{it!=null}&&hints.filterNotNull().distinct().size==ordered.size
            ordered.forEachIndexed{i,e->put(e.person.id,if(distinct)PersonCue(suffixes[e.person.id])else PersonCue(ordinal="Contact ${i+1} of ${ordered.size}"))}
        }
    }
}
internal fun personActionName(entry:Entry,cue:PersonCue?):String =
    listOfNotNull(entry.person.name,cue?.spokenHint()).joinToString(", ")
internal fun chooserCaption(entry:Entry,cue:PersonCue?,groups:Set<String>):String =
    listOf(contactCaption(entry.person,groups,cue?.suffix!=null),cue?.hint().orEmpty()).filter{it.isNotBlank()}.joinToString(" • ")
internal fun filterPeople(entries:List<Entry>,query:String,mode:String,groups:(Entry)->Set<String>):List<Entry>{
    val q=query.trim()
    fun match(value:String,phone:Boolean=false):Boolean {
        if(q.isBlank())return value.isNotBlank()
        return Directory.visible(listOf(if(phone)Contact(id="",name="",phone=value)else Contact(id="",name=value)),q).isNotEmpty()
    }
    val found=entries.filter{e->
        val c=e.person
        val phone={e.phones.any{match(it,true)}}
        val all={q.isBlank()||match(c.name)||e.emails.any{match(it)}||match(c.organization)||match(c.title)||match(c.department)||phone()||match(c.address)||match(c.website)||match(c.birthday)||groups(e).any{match(it)}}
        when(mode){"Phone"->phone();"Email"->e.emails.any{match(it)};"Company"->match(c.organization)||match(c.title)||match(c.department);"Notes"->match(c.note);"Favorites"->c.favorite&&all();else->all()}
    }
    val rank=Directory.visible(found.map{it.person},"").mapIndexed{i,c->c.id to i}.toMap()
    return found.sortedBy{rank[it.person.id]?:Int.MAX_VALUE}
}
@Composable private fun H(text:String,p:HomeColors,modifier:Modifier=Modifier){Text(text,modifier.semantics{heading()},color=p.muted,fontSize=11.sp,fontWeight=FontWeight.Medium)}
@Composable private fun Card(p:HomeColors,modifier:Modifier=Modifier,content:@Composable ColumnScope.()->Unit){
    Column(modifier.fillMaxWidth().shadow(2.dp,RoundedCornerShape(11.dp)).clip(RoundedCornerShape(11.dp)).background(p.row).border(1.dp,p.rule,RoundedCornerShape(11.dp)),content=content)
}
/** Lazy rows share one card perimeter. Internal dividers are drawn separately
 * at the text inset, so they never double the border or stroke the avatar gutter. */
internal fun Modifier.contactCardSegment(p:HomeColors,first:Boolean,last:Boolean):Modifier {
    val radius=11.dp
    val shape=RoundedCornerShape(topStart=if(first)radius else 0.dp,topEnd=if(first)radius else 0.dp,
        bottomStart=if(last)radius else 0.dp,bottomEnd=if(last)radius else 0.dp)
    return clip(shape).background(p.row).drawBehind {
        val w=size.width;val h=size.height
        val stroke=.8.dp.toPx();val inset=stroke/2f
        val r=radius.toPx().coerceAtMost((minOf(w,h)/2f-inset).coerceAtLeast(0f))
        val left=inset;val right=w-inset;val top=inset;val bottom=h-inset
        val t=if(first)r else 0f;val b=if(last)r else 0f;val k=.55228475f
        val outline=Path().apply{
            moveTo(left,if(first)top+t else 0f)
            if(first){
                cubicTo(left,top+t*(1-k),left+t*(1-k),top,left+t,top)
                lineTo(right-t,top);cubicTo(right-t*(1-k),top,right,top+t*(1-k),right,top+t)
            }else moveTo(right,0f)
            lineTo(right,if(last)bottom-b else h)
            if(last){
                cubicTo(right,bottom-b*(1-k),right-b*(1-k),bottom,right-b,bottom)
                lineTo(left+b,bottom);cubicTo(left+b*(1-k),bottom,left,bottom-b*(1-k),left,bottom-b)
            }else moveTo(left,h)
            lineTo(left,if(first)top+t else 0f)
        }
        drawPath(outline,p.rule,style=Stroke(stroke))
    }
}
@Composable private fun Chip(text:String,selected:Boolean,p:HomeColors,click:()->Unit){
    Box(Modifier.semantics{this.selected=selected}.heightIn(min=29.dp).clip(RoundedCornerShape(19.dp)).background(if(selected)p.pill else p.header)
        .then(if(selected)Modifier else Modifier.border(1.dp,p.rule,RoundedCornerShape(19.dp))).clickable(onClick=click).padding(horizontal=12.dp,vertical=6.dp),contentAlignment=Alignment.Center){
        Text(text,color=if(selected)p.cobalt else p.ink,fontSize=12.sp,fontWeight=if(selected)FontWeight.Medium else FontWeight.Normal)
    }
}
@Composable private fun Input(value:String,change:(String)->Unit,placeholder:String,p:HomeColors,modifier:Modifier=Modifier,
    autofocus:Boolean=false,onDone:()->Unit={},voice:VoiceControl?=null,filters:(()->Unit)?=null){
    val focus=remember{FocusRequester()};val manager=LocalFocusManager.current
    LaunchedEffect(autofocus){if(autofocus)focus.requestFocus()}
    Box(modifier.heightIn(min=48.dp),contentAlignment=Alignment.Center){
      Box(Modifier.matchParentSize().padding(vertical=5.dp).shadow(1.dp,RoundedCornerShape(9.dp)).clip(RoundedCornerShape(9.dp))
          .background(p.row).border(.8.dp,p.rule,RoundedCornerShape(9.dp)))
      Row(Modifier.fillMaxWidth().heightIn(min=48.dp).padding(start=11.dp,end=3.dp),verticalAlignment=Alignment.CenterVertically){
        Glyph("search",p.muted,18);Spacer(Modifier.width(8.dp))
        BasicTextField(value,change,singleLine=true,textStyle=TextStyle(color=p.ink,fontSize=14.sp),cursorBrush=SolidColor(p.cobalt),
            modifier=Modifier.weight(1f).focusRequester(focus).testTag("contact-search").semantics{contentDescription=placeholder},
            keyboardOptions=KeyboardOptions(imeAction=ImeAction.Search),keyboardActions=KeyboardActions(onSearch={onDone();manager.clearFocus()}),
            decorationBox={inner->Box{if(value.isBlank())Text(placeholder,color=p.muted,fontSize=14.sp,maxLines=1,overflow=TextOverflow.Ellipsis);inner()}})
        if(value.isNotEmpty())Box(Modifier.size(48.dp).semantics{contentDescription="Clear search"}.clickable{change("")},contentAlignment=Alignment.Center){
            Box(Modifier.size(16.dp).clip(CircleShape).background(p.muted.copy(alpha=.7f)),contentAlignment=Alignment.Center){Glyph("close",p.row,12)}}
        if(voice!=null)IconTap("mic",if(voice.listening)"Stop voice search"else"Voice search",p.muted,action=voice.startOrStop)
        if(filters!=null)IconTap("sliders","Search filters",p.muted,action=filters)
    }
  }
}
@Composable private fun PersonRow(e:Entry,p:HomeColors,labels:Set<String>,query:String,search:Boolean,star:Boolean,
    open:(Entry)->Unit,communicate:(Entry,Boolean)->Unit,cue:PersonCue?){
    val c=e.person
    val suffix=cue?.suffix
    val spoken=cue?.let{listOfNotNull(c.name,Directory.listCaption(c),it.spokenHint(),if(c.favorite)"Favorite"else null).joinToString(", ")}
    BoxWithConstraints(Modifier.fillMaxWidth().heightIn(min=if(search)64.dp else 48.dp).padding(horizontal=10.dp),contentAlignment=Alignment.CenterStart){
      val stacked=maxWidth<305.dp||LocalDensity.current.fontScale>1.2f
      val textLines=if(stacked)Int.MAX_VALUE else 2
      val detail:@Composable (Modifier)->Unit={layout->
        Row(layout.heightIn(min=48.dp).then(if(spoken!=null)Modifier.semantics{contentDescription=spoken}else Modifier).clickable{open(e)}.padding(vertical=if(search)6.dp else 5.dp),verticalAlignment=Alignment.CenterVertically){
            Box{
                HomeAvatar(e,p,if(search)37 else 31)
                if(search&&c.favorite)Box(Modifier.align(Alignment.BottomEnd).size(14.dp).clip(CircleShape).background(p.row),contentAlignment=Alignment.Center){Glyph("star-fill",gold,12)}
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)){
                Row(verticalAlignment=Alignment.CenterVertically){
                    val index=if(query.isNotBlank())c.name.indexOf(query.trim(),ignoreCase=true)else -1
                    val title=buildAnnotatedString{
                        if(index<0)append(c.name)else{append(c.name.substring(0,index));withStyle(SpanStyle(background=p.pill)){append(c.name.substring(index,index+query.trim().length))};append(c.name.substring(index+query.trim().length))}
                    }
                    Text(title,color=p.ink,fontSize=14.sp,fontWeight=FontWeight.SemiBold,modifier=Modifier.weight(1f,fill=false),maxLines=textLines,overflow=if(stacked)TextOverflow.Clip else TextOverflow.Ellipsis)
                    if(star&&c.favorite){Spacer(Modifier.width(4.dp));Glyph("star-fill",gold,13)}
                }
                val number=if(suffix!=null)"" else e.phones.firstOrNull().orEmpty()
                val info=(labels.sorted()+listOf(c.organization)).filter{it.isNotBlank()}.distinct().joinToString(" • ")
                if(search){
                    Text(if(suffix!=null)Directory.listCaption(c)else number.ifBlank{e.emails.firstOrNull()?:"No phone number"},color=p.muted,fontSize=12.sp,maxLines=textLines,overflow=if(stacked)TextOverflow.Clip else TextOverflow.Ellipsis)
                    if(info.isNotBlank()&&suffix==null)Text(info,color=p.muted,fontSize=12.sp,maxLines=textLines,overflow=if(stacked)TextOverflow.Clip else TextOverflow.Ellipsis)
                }else Text(if(suffix!=null)Directory.listCaption(c)else listOf(number,info).filter{it.isNotBlank()}.joinToString(" • ").ifBlank{e.emails.firstOrNull()?:"Contact"},color=p.muted,fontSize=12.sp,maxLines=textLines,overflow=if(stacked)TextOverflow.Clip else TextOverflow.Ellipsis)
                cue?.hint()?.let{Text(it,color=p.muted,fontSize=11.sp)}
            }
        }
      }
      val valid=e.phones.any{Contact(phone=it).dialDigits()!=null}
      val actions:@Composable RowScope.()->Unit={
        IconTap("phone","Dial "+personActionName(e,cue),p.ink,enabled=valid,glyphSize=20){communicate(e,false)}
        IconTap("message","Message "+personActionName(e,cue),p.ink,enabled=valid,glyphSize=20){communicate(e,true)}
      }
      if(stacked)Column(Modifier.fillMaxWidth()){
          detail(Modifier.fillMaxWidth())
          Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End,verticalAlignment=Alignment.CenterVertically,content=actions)
      }else Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){detail(Modifier.weight(1f));actions.invoke(this)}
    }
}
private fun LazyListScope.Rows(entries:List<Entry>,p:HomeColors,metadata:PeopleMetadata,query:String="",search:Boolean=false,star:Boolean=false,identityEntries:List<Entry> = entries,
    open:(Entry)->Unit,communicate:(Entry,Boolean)->Unit){
    val cues=peopleCues(identityEntries)
    if(entries.isEmpty())item{Card(p,Modifier.padding(horizontal=15.dp)){Text("No contacts to show",Modifier.padding(16.dp),color=p.muted,fontSize=14.sp)}}
    itemsIndexed(entries,key={_,e->"people:"+e.person.id}){i,e->
        Column(Modifier.padding(horizontal=15.dp).fillMaxWidth().contactCardSegment(p,i==0,i==entries.lastIndex)){
            if(i>0)HorizontalDivider(Modifier.padding(start=if(search)58.dp else 51.dp),color=p.rule,thickness=.7.dp)
            PersonRow(e,p,metadata.groups(e),query,search,star,open,communicate,cues[e.person.id])
        }
    }
}
/** A real nested page, with fixed navigation chrome and a lazy, unbounded body.
 * Insets are supplied by MainActivity so headers and the keyboard are not double-padded. */
@Composable internal fun PeopleToolPage(title:String,subtitle:String,p:HomeColors,back:()->Unit,
    tag:String,action:(@Composable RowScope.()->Unit)?=null,scrollState:LazyListState?=null,
    backEnabled:Boolean=true,content:LazyListScope.()->Unit){
    val fallback=rememberLazyListState()
    Column(Modifier.fillMaxSize().background(p.canvas).testTag(tag)){
        // Align all tool subpages with the Calendar-derived Account & Settings
        // navigation chrome. Keep action labels reachable at large font scales.
        BoxWithConstraints(Modifier.fillMaxWidth()){
            val stacked=action!=null&&(maxWidth<320.dp||LocalDensity.current.fontScale>1.35f)
            Column(Modifier.fillMaxWidth().padding(horizontal=5.dp)){
                Row(Modifier.fillMaxWidth().heightIn(min=56.dp).padding(vertical=5.dp),verticalAlignment=Alignment.CenterVertically){
                    IconTap("back","Back",p.ink,enabled=backEnabled,action=back)
                    Column(Modifier.weight(1f).padding(end=7.dp)){
                        Text(title,Modifier.semantics{heading()},color=p.ink,fontSize=19.sp,lineHeight=24.sp,fontWeight=FontWeight.SemiBold)
                        if(subtitle.isNotBlank())Text(subtitle,color=p.muted,fontSize=12.sp,lineHeight=16.sp)
                    }
                    if(!stacked)action?.invoke(this)
                }
                if(stacked&&action!=null)Row(Modifier.fillMaxWidth().padding(start=48.dp,end=7.dp),horizontalArrangement=Arrangement.End,
                    verticalAlignment=Alignment.CenterVertically){action.invoke(this)}
            }
        }
        HorizontalDivider(thickness=.7.dp,color=p.rule)
        LazyColumn(Modifier.fillMaxWidth().weight(1f),state=scrollState?:fallback,
            contentPadding=PaddingValues(horizontal=12.dp,vertical=13.dp),verticalArrangement=Arrangement.spacedBy(12.dp),content=content)
    }
}
@Composable private fun ToolChoice(icon:String,title:String,detail:String,p:HomeColors,selected:Boolean?=null,action:()->Unit){
    Row(Modifier.fillMaxWidth().heightIn(min=50.dp).then(if(selected!=null)Modifier.selectable(selected,role=Role.RadioButton,onClick=action)else Modifier.clickable(onClick=action)).padding(horizontal=12.dp,vertical=9.dp),
        verticalAlignment=Alignment.CenterVertically){
        Glyph(icon,p.ink,18);Spacer(Modifier.width(9.dp))
        Column(Modifier.weight(1f)){Text(title,color=p.ink,fontSize=13.sp,fontWeight=FontWeight.SemiBold)
            if(detail.isNotBlank())Text(detail,color=p.muted,fontSize=11.5.sp,lineHeight=15.sp)}
        if(selected!=null){if(selected)Glyph("check",p.cobalt,19)else Spacer(Modifier.width(19.dp))}
        else Glyph("chevron",p.muted,16)
    }
}
/** Keep the last search position and choices when opening one result; never persist it to a Bundle. */
internal class SearchViewportState(initialQuery:String="",initialAutofocus:Boolean=false){
    var query by mutableStateOf(initialQuery)
    var mode by mutableStateOf("All")
    var reverse by mutableStateOf(false)
    var autofocus by mutableStateOf(initialAutofocus)
    var resetResults by mutableStateOf(false)
    val scroll=LazyListState()
}
@Composable internal fun PeopleSearchPage(entries:List<Entry>,p:HomeColors,viewport:SearchViewportState,onBack:()->Unit,
    open:(Entry)->Unit,communicate:(Entry,Boolean)->Unit,voice:VoiceControl,metadata:PeopleMetadata,isDevice:Boolean=entries.any{it.system!=null},onSubpageChanged:(Boolean)->Unit={}){
    val query=viewport.query
    val onQueryChange:(String)->Unit={if(it!=viewport.query){viewport.query=it;viewport.resetResults=true}}
    val mode=viewport.mode
    val reverse=viewport.reverse
    var filter by remember(isDevice){mutableStateOf(false)}
    val focus=LocalFocusManager.current
    val keyboard=LocalSoftwareKeyboardController.current
    val scroll=viewport.scroll
    fun hideSearchKeyboard(){viewport.autofocus=false;focus.clearFocus();keyboard?.hide()}
    fun showFilters(){if(voice.listening)voice.startOrStop();hideSearchKeyboard();filter=true}
    fun exitFilters(){hideSearchKeyboard();filter=false}
    LaunchedEffect(viewport){if(!viewport.autofocus)hideSearchKeyboard()}
    LaunchedEffect(filter,viewport.resetResults){
        if(!filter&&viewport.resetResults){scroll.scrollToItem(0);viewport.resetResults=false}
    }
    SideEffect{onSubpageChanged(filter)}
    val modes=listOf("All","Phone","Email","Company","Notes","Favorites")
    val found=remember(entries,query,mode,reverse,metadata.labels){
        filterPeople(entries,query,mode,metadata::groups).let{if(reverse)it.reversed()else it}
    }
    val labeled=remember(found,query,metadata.labels){if(query.isBlank())emptyList()else found.flatMap{e->metadata.groups(e).sorted().map{it to e}}}
    val cues=remember(entries){peopleCues(entries)}
    fun select(e:Entry){metadata.rememberQuery(query);hideSearchKeyboard();open(e)}
    fun back(){hideSearchKeyboard();onBack()}
    BackHandler{if(filter)exitFilters()else back()}
    if(filter){
        PeopleToolPage("Search filters",if(isDevice)"Device contacts · read-only"else"Private Grapsee contacts",p,::exitFilters,"search-filters-page",
            action={TextButton(onClick=::exitFilters){Text("Done",color=p.cobalt)}}){
            item{H("MATCH IN",p)}
            item{Card(p){modes.forEachIndexed{i,title->
                ToolChoice("search",title,if(mode==title)"Selected"else"Search this field",p,mode==title){if(viewport.mode!=title){viewport.mode=title;viewport.resetResults=true}}
                if(i<modes.lastIndex)HorizontalDivider(color=p.rule)
            }}}
            item{H("SORT ORDER",p)}
            item{Card(p){
                ToolChoice("sliders","A–Z","Ascending by name",p,!reverse){if(viewport.reverse){viewport.reverse=false;viewport.resetResults=true}}
                HorizontalDivider(color=p.rule)
                ToolChoice("sliders","Z–A","Descending by name",p,reverse){if(!viewport.reverse){viewport.reverse=true;viewport.resetResults=true}}
            }}
            item{Text("Search filters only change which contacts are shown. They do not edit saved contacts.",color=p.muted,fontSize=12.sp)}
        }
        return
    }
    Column(Modifier.fillMaxSize().background(p.canvas)){
        Spacer(Modifier.height(21.dp))
        Row(Modifier.padding(end=15.dp).fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            IconTap("back","Back",p.ink,action=::back)
            Input(query,onQueryChange,"Search contacts",p,Modifier.weight(1f),viewport.autofocus,{metadata.rememberQuery(query);viewport.autofocus=false},voice,::showFilters)
        }
        Spacer(Modifier.height(15.dp))
        LazyRow(contentPadding=PaddingValues(horizontal=15.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
            items(modes){title->Chip(if(title=="Favorites")"★ Favorites"else title,mode==title,p){if(viewport.mode!=title){viewport.mode=title;viewport.resetResults=true}}}
        }
        Spacer(Modifier.height(12.dp));HorizontalDivider(color=p.rule)
        LazyColumn(Modifier.weight(1f).testTag("contact-search-results"),state=scroll,contentPadding=PaddingValues(top=16.dp,bottom=16.dp)){
            item{
                Row(Modifier.fillMaxWidth().padding(horizontal=15.dp),verticalAlignment=Alignment.CenterVertically){
                    H("RECENT SEARCHES",p,Modifier.weight(1f));Text(if(isDevice)"Device · read-only"else"Private",color=p.muted,fontSize=10.5.sp,modifier=Modifier.padding(end=6.dp));if(metadata.recent.isNotEmpty())Text("Clear",fontSize=12.sp,color=p.cobalt,modifier=Modifier.clickable{metadata.clearQueries()}.padding(5.dp))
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
            Rows(found,p,metadata,query,search=true,identityEntries=entries,open=::select,communicate={e,m->metadata.rememberQuery(query);hideSearchKeyboard();communicate(e,m)})
            if(labeled.isNotEmpty()){
                item{Spacer(Modifier.height(18.dp));H("RESULTS FROM LABELS",p,Modifier.padding(horizontal=15.dp));Spacer(Modifier.height(8.dp))}
                itemsIndexed(labeled,key={_,it->it.first.length.toString()+":"+it.first+":"+it.second.person.id}){i,(label,e)->
                    Column(Modifier.padding(horizontal=15.dp).fillMaxWidth().contactCardSegment(p,i==0,i==labeled.lastIndex)){
                        if(i>0)HorizontalDivider(Modifier.padding(start=38.dp),color=p.rule,thickness=.7.dp)
                        Row(Modifier.fillMaxWidth().heightIn(min=48.dp).clickable{select(e)}.padding(horizontal=12.dp,vertical=7.dp),verticalAlignment=Alignment.CenterVertically){
                            Glyph("tag",p.muted,18);Spacer(Modifier.width(10.dp));Column(Modifier.weight(1f)){Text("$label > ${e.person.name}",fontSize=14.sp,fontWeight=FontWeight.Medium,color=p.ink)
                                cues[e.person.id]?.hint()?.let{Text(it,fontSize=11.sp,color=p.muted)}}
                            Text("1 match",fontSize=12.sp,color=p.muted);Spacer(Modifier.width(6.dp));Glyph("chevron",p.muted,15)
                        }
                    }
                }
            }
        }
    }
}
internal class FavoritesViewportState{
    val query=mutableStateOf("")
    val mode=mutableStateOf(GROUP_ALL)
    val reverse=mutableStateOf(false)
    val scroll=LazyListState()
}
@Composable internal fun PeopleFavoritesPage(entries:List<Entry>,p:HomeColors,isDevice:Boolean,viewport:FavoritesViewportState,onBack:()->Unit,open:(Entry)->Unit,
    communicate:(Entry,Boolean)->Unit,add:()->Unit,favorite:(Entry,Boolean)->Unit,metadata:PeopleMetadata,myCard:Entry?=null,onSubpageChanged:(Boolean)->Unit={}){
    var query by viewport.query;var mode by viewport.mode;var reverse by viewport.reverse
    var tool by remember(isDevice){mutableStateOf("")};var chooser by remember(isDevice){mutableStateOf("")}
    val focus=LocalFocusManager.current
    val keyboard=LocalSoftwareKeyboardController.current
    val scroll=viewport.scroll
    fun select(entry:Entry){focus.clearFocus();keyboard?.hide();open(entry)}
    fun useNumber(entry:Entry,message:Boolean){focus.clearFocus();keyboard?.hide();communicate(entry,message)}
    fun showTool(value:String){focus.clearFocus();keyboard?.hide();tool=value;chooser=""}
    fun closeTool(){focus.clearFocus();keyboard?.hide();tool="";chooser=""}
    SideEffect{onSubpageChanged(tool.isNotEmpty())}
    LaunchedEffect(isDevice,entries.isEmpty()){if(isDevice&&entries.isEmpty()){query="";chooser="";tool="";mode=GROUP_ALL}}
    val favorites=remember(entries,metadata.labels){filterPeople(entries,"","Favorites",metadata::groups)}
    val favoriteIds=favorites.filter{it.phones.any{n->Contact(phone=n).dialDigits()!=null}}.mapTo(mutableSetOf()){it.person.id}
    val pinIds=reconcilePinOrder(metadata.pins(isDevice),favoriteIds)
    val pins=pinIds.mapNotNull{id->favorites.find{it.person.id==id}}
    val cues=remember(entries){peopleCues(entries)}
    val labels=featuredLabels(favorites.flatMap{metadata.groups(it)}.distinct().sorted(),listOf("VIP","Family","Work"))
    LaunchedEffect(isDevice,entries,pinIds){if(isDevice&&entries.isNotEmpty()&&pinIds!=metadata.pins(true))metadata.setPins(true,pinIds)}
    val chips=listOf(GROUP_ALL to favorites.size,GROUP_SPEED to pins.size)+labels.map{title->groupLabelKey(title) to favorites.count{title in metadata.groups(it)}}
    fun chipTitle(key:String)=groupTitle(key,"All Favorites").let{if(key.startsWith("label:")&&it in setOf("All Favorites","Speed Dial"))"$it (label)"else it}
    val matching=filterPeople(favorites,query,"All",metadata::groups)
    val found=if(mode==GROUP_SPEED)pins.filter{it in matching}else groupMembers(matching,mode,metadata::groups).let{if(reverse)it.reversed()else it}
    LaunchedEffect(chips.map{it.first}){if(chips.none{it.first==mode})mode=GROUP_ALL}
    BackHandler{if(tool.isNotEmpty())closeTool()else onBack()}
    if(tool.isNotEmpty()){
        key(tool){
            val heading=when(tool){"add"->"Add favorites";"pins"->"Manage speed dial";else->"Favorite filters"}
            PeopleToolPage(heading,if(isDevice)"Device contacts"else"Private Grapsee contacts",p,::closeTool,"favorites-"+tool+"-page",
                action={TextButton(onClick=::closeTool){Text("Done",color=p.cobalt)}}){
                if(tool=="filter"){
                    item{H("SHOW FAVORITES",p)}
                    item{Card(p){chips.forEachIndexed{i,(key,count)->
                        ToolChoice("star","${chipTitle(key)} ($count)",if(mode==key)"Selected"else"Show contacts",p,mode==key){mode=key}
                        if(i<chips.lastIndex)HorizontalDivider(color=p.rule)
                    }}}
                    item{H("SORT ORDER",p)}
                    item{Card(p){
                        if(mode==GROUP_SPEED)Text("Speed dial follows your pin order.",Modifier.padding(14.dp),fontSize=13.sp,color=p.muted)
                        else{
                            ToolChoice("sliders","A–Z","Ascending by name",p,!reverse){reverse=false}
                            HorizontalDivider(color=p.rule);ToolChoice("sliders","Z–A","Descending by name",p,reverse){reverse=true}
                        }
                    }}
                }else{
                    if(isDevice&&tool=="add")item{Card(p){Text("Device favorites are managed by the system contact editor. Choose a contact to open it there; Grapsee does not write device data.",Modifier.padding(14.dp),fontSize=13.sp,color=p.muted)}}
                    if(tool=="pins"){
                        item{Card(p){Text(if(isDevice)"Device pins are for this session only."else"Pin and reorder up to six private favorites.",Modifier.padding(14.dp),fontSize=13.sp,color=p.muted)}}
                        item{H("PINNED SLOTS (${pins.size}/6)",p)}
                        if(pins.isEmpty())item{Card(p){Text("No pinned contacts yet.",Modifier.padding(14.dp),color=p.muted,fontSize=13.sp)}}
                        itemsIndexed(pins,key={_,e->"pin:"+e.person.id}){i,e->Card(p){
                            Column(Modifier.padding(12.dp)){
                                Row(verticalAlignment=Alignment.CenterVertically){HomeAvatar(e,p,33);Spacer(Modifier.width(9.dp));Column(Modifier.weight(1f)){
                                    Text("${i+1}. ${e.person.name}",color=p.ink,fontSize=14.sp,fontWeight=FontWeight.Medium)
                                    Text(chooserCaption(e,cues[e.person.id],metadata.groups(e)),color=p.muted,fontSize=12.sp)
                                }}
                                Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
                                    TextButton(modifier=Modifier.weight(1f),enabled=i>0,onClick={val ids=pins.map{it.person.id}.toMutableList();val moved=ids.removeAt(i);ids.add(i-1,moved);metadata.setPins(isDevice,ids)}){Text("Move up")}
                                    TextButton(modifier=Modifier.weight(1f),enabled=i<pins.lastIndex,onClick={val ids=pins.map{it.person.id}.toMutableList();val moved=ids.removeAt(i);ids.add(i+1,moved);metadata.setPins(isDevice,ids)}){Text("Move down")}
                                }
                                TextButton(modifier=Modifier.fillMaxWidth(),onClick={metadata.setPins(isDevice,pins.map{it.person.id}.filterNot{it==e.person.id})}){Text("Remove pin",color=p.cobalt)}
                            }
                        }}
                    }
                    item{H(if(tool=="pins")"CHOOSE A FAVORITE"else"CHOOSE CONTACTS",p)}
                    item{Input(chooser,{chooser=it},"Find contact",p,Modifier.fillMaxWidth())}
                    val candidates=filterPeople(if(tool=="pins")favorites.filter{it !in pins && it.phones.any{n->Contact(phone=n).dialDigits()!=null}}else entries,chooser,"All",metadata::groups)
                    if(tool=="pins"&&pins.size>=6)item{Card(p){Text("Six speed-dial slots are filled. Remove a pin to choose another.",Modifier.padding(14.dp),color=p.muted,fontSize=13.sp)}}
                    else if(candidates.isEmpty())item{Card(p){Text("No matching contacts.",Modifier.padding(14.dp),color=p.muted,fontSize=13.sp)}}
                    else items(candidates,key={e->"candidate:"+e.person.id}){e->Card(p){
                        val sub=if(tool=="pins")"Add speed dial pin"else if(e.person.favorite)"Remove from favorites"else"Add to favorites"
                        Row(Modifier.fillMaxWidth().heightIn(min=58.dp).clickable{
                            if(tool=="pins"){if(pins.size<6)metadata.setPins(isDevice,pins.map{it.person.id}+e.person.id)}
                            else{favorite(e,!e.person.favorite);if(isDevice)closeTool()}
                        }.padding(11.dp),verticalAlignment=Alignment.CenterVertically){
                            HomeAvatar(e,p,35);Spacer(Modifier.width(9.dp));Column(Modifier.weight(1f)){
                                Text(e.person.name,color=p.ink,fontSize=14.sp,fontWeight=FontWeight.Medium)
                                Text(chooserCaption(e,cues[e.person.id],metadata.groups(e)),color=p.muted,fontSize=12.sp)
                                Text(sub,color=p.cobalt,fontSize=11.sp)
                            }
                            Glyph(if(tool=="pins")"plus"else if(e.person.favorite)"star-fill"else"star",p.cobalt,19)
                        }
                    }}
                    if(tool=="add")item{Card(p){ToolChoice("plus","Create a new contact","Add a person to your address book",p){closeTool();add()}}}
                }
            }
        }
        return
    }
    LazyColumn(Modifier.fillMaxSize().background(p.canvas),state=scroll,contentPadding=PaddingValues(bottom=12.dp)){
        item{
            Spacer(Modifier.height(24.dp))
            Row(Modifier.padding(horizontal=15.dp).fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                if(myCard!=null)HomeAvatar(myCard,p,31)else Box(Modifier.size(31.dp).clip(CircleShape).background(p.pill),contentAlignment=Alignment.Center){Glyph("person",p.cobalt,22)}
                Spacer(Modifier.width(10.dp));Column(Modifier.weight(1f)){Text("Favorites",fontSize=20.sp,fontWeight=FontWeight.SemiBold,color=p.ink);Text("${favorites.size} starred contacts • ${if(isDevice)"Device"else"Private"}",fontSize=12.sp,color=p.muted)}
                IconTap("plus","Add favorites",p.ink){showTool("add")};IconTap("reorder","Manage speed dial",p.ink){showTool("pins")}
            }
            Spacer(Modifier.height(13.dp));Input(query,{query=it},"Search favorites...",p,Modifier.fillMaxWidth().padding(horizontal=15.dp),filters={showTool("filter")})
            Spacer(Modifier.height(15.dp))
            LazyRow(contentPadding=PaddingValues(horizontal=15.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){items(chips){(key,count)->Chip("${chipTitle(key)} ($count)",mode==key,p){mode=key}}}
            Spacer(Modifier.height(17.dp));Row(Modifier.padding(horizontal=15.dp),verticalAlignment=Alignment.CenterVertically){H("PINNED SPEED DIAL (${pins.size})",p);Spacer(Modifier.width(5.dp));Glyph("star-fill",gold,14)}
            Spacer(Modifier.height(8.dp))
            if(pins.isEmpty())Text("Choose up to six favorites to pin.",Modifier.fillMaxWidth().padding(horizontal=15.dp).clickable{showTool("pins")}.padding(vertical=8.dp),color=p.cobalt,fontSize=12.sp)
            else BoxWithConstraints(Modifier.fillMaxWidth()){
              val fontScale=LocalDensity.current.fontScale
              val wideFont=fontScale>1.2f
              val cell=if(wideFont)(60f*fontScale).coerceAtLeast(72f).dp else ((maxWidth-65.dp)/6f).coerceAtLeast(48.dp)
              val avatar=minOf(49,(cell.value-2).toInt())
              LazyRow(contentPadding=PaddingValues(horizontal=15.dp),horizontalArrangement=Arrangement.spacedBy(7.dp)){
                itemsIndexed(pins,key={_,e->e.person.id}){i,e->
                    Column(Modifier.width(cell).heightIn(min=48.dp).semantics{contentDescription="Speed dial ${i+1}, "+personActionName(e,cues[e.person.id])}.clickable{if(e.phones.any{Contact(phone=it).dialDigits()!=null})useNumber(e,false)else select(e)},horizontalAlignment=Alignment.CenterHorizontally){
                        Box{HomeAvatar(e,p,avatar);Box(Modifier.align(Alignment.BottomEnd).size(16.dp).clip(CircleShape).background(p.row),contentAlignment=Alignment.Center){Glyph("star-fill",gold,13)}}
                        Spacer(Modifier.height(4.dp));Text(e.person.name,color=p.ink,fontSize=12.sp,fontWeight=FontWeight.Medium,textAlign=TextAlign.Center,maxLines=if(wideFont)Int.MAX_VALUE else 2,overflow=if(wideFont)TextOverflow.Clip else TextOverflow.Ellipsis);Text("Speed Dial ${i+1}",fontSize=10.sp,color=p.muted,textAlign=TextAlign.Center)
                    }
                }
            }
            }
            Spacer(Modifier.height(20.dp));H("${chipTitle(mode).uppercase(Locale.ROOT)} (${found.size})",p,Modifier.padding(horizontal=15.dp));Spacer(Modifier.height(8.dp))
        }
        Rows(found,p,metadata,star=true,identityEntries=entries,open=::select,communicate=::useNumber)
    }
}

internal class GroupsViewportState{
    var detail by mutableStateOf<String?>(null)
        private set
    val listSearch=mutableStateOf(false)
    val listQuery=mutableStateOf("")
    val detailSearch=mutableStateOf(false)
    val detailQuery=mutableStateOf("")
    var focusSearch by mutableStateOf(false)
    val groupsScroll=LazyListState()
    var detailScroll by mutableStateOf(LazyListState())
        private set
    fun show(key:String?){
        if(detail==key)return
        detail=key;detailSearch.value=false;detailQuery.value="";focusSearch=false
        detailScroll=LazyListState()
    }
    fun clear(){show(null);listSearch.value=false;listQuery.value="";focusSearch=false}
}
@Composable internal fun PeopleGroupsPage(entries:List<Entry>,p:HomeColors,isDevice:Boolean,viewport:GroupsViewportState,onBack:()->Unit,
    open:(Entry)->Unit,communicate:(Entry,Boolean)->Unit,onOpenFavorites:()->Unit,metadata:PeopleMetadata,onSubpageChanged:(Boolean)->Unit={}){
    val detail=viewport.detail
    var search by (if(detail==null)viewport.listSearch else viewport.detailSearch)
    var query by (if(detail==null)viewport.listQuery else viewport.detailQuery)
    var editing by remember(isDevice){mutableStateOf(false)}
    var oldTitle by remember{mutableStateOf<String?>(null)}
    var title by remember{mutableStateOf("")}
    var members by remember{mutableStateOf(setOf<String>())}
    var memberQuery by remember{mutableStateOf("")}
    var remove by remember{mutableStateOf(false)}
    var manage by remember(isDevice){mutableStateOf(false)}
    var draftTitle by remember(isDevice){mutableStateOf("")}
    var draftMembers by remember(isDevice){mutableStateOf(setOf<String>())}
    var discard by remember(isDevice){mutableStateOf(false)}
    var conflict by remember(isDevice){mutableStateOf(false)}
    var manageQuery by remember(isDevice){mutableStateOf("")}
    val focus=LocalFocusManager.current
    val keyboard=LocalSoftwareKeyboardController.current
    val groupsScroll=viewport.groupsScroll
    val detailScroll=viewport.detailScroll
    fun closeKeyboard(){viewport.focusSearch=false;focus.clearFocus();keyboard?.hide()}
    fun select(entry:Entry){closeKeyboard();open(entry)}
    fun useNumber(entry:Entry,message:Boolean){closeKeyboard();communicate(entry,message)}
    fun showDetail(key:String?){closeKeyboard();viewport.show(key)}
    SideEffect{onSubpageChanged(editing||manage)}
    val featured=listOf("Family","Work","Favorites","Friends")
    val allLabels=if(isDevice)entries.filter{it.system?.groupsKnown!=false}.flatMap{metadata.groups(it)}.distinct().sorted()else metadata.labels.keys.sorted()
    val cues=remember(entries){peopleCues(entries)}
    fun membersOf(key:String)=groupMembers(entries,key,metadata::groups)
    fun featuredKey(name:String)=if(name=="Favorites")GROUP_FAVORITES else groupLabelKey(allLabels.firstOrNull{it.equals(name,true)}?:name)
    fun displayGroup(key:String)=groupTitle(key).let{if(key.startsWith("label:")&&it in setOf("Favorites","Unlabeled Contacts"))"$it (label)"else it}
    LaunchedEffect(isDevice,entries.isEmpty()){if(isDevice&&entries.isEmpty()){viewport.clear();editing=false;manage=false;remove=false;memberQuery="";members=emptySet();title="";oldTitle=null;discard=false;conflict=false;draftMembers=emptySet();draftTitle="";manageQuery=""}}
    fun beginEdit(name:String?){
        focus.clearFocus();keyboard?.hide()
        if(isDevice){manage=true;return}
        val realName=name?.takeIf{it in allLabels}
        oldTitle=realName;title=name.orEmpty();members=realName?.let { metadata.labels[it] }.orEmpty()
        draftTitle=title;draftMembers=members;memberQuery="";editing=true
    }
    fun finishEdit(){focus.clearFocus();keyboard?.hide();editing=false;memberQuery="";members=emptySet();draftMembers=emptySet();title="";draftTitle="";oldTitle=null}
    fun saveEdit(){
        val old=oldTitle
        // Metadata can be reconciled when returning from the device editor or
        // when an expired trash item disappears. Never write a stale draft.
        if(old!=null && metadata.labels[old]!=draftMembers){conflict=true;return}
        if(!metadata.validLabel(title,old))return
        val live=entries.filter{it.system==null}.mapTo(mutableSetOf()){it.person.id}
        val retained=old?.let{metadata.labels[it]}.orEmpty().filterNot{it in live}.toSet()
        val safeMembers=members.intersect(live)+retained
        val saved=title.trim()
        metadata.saveLabel(old,saved,safeMembers)
        if(detail?.startsWith("label:")==true && (old==null||detail==groupLabelKey(old)))showDetail(groupLabelKey(saved))
        finishEdit()
    }
    fun back(){
        closeKeyboard()
        when{
            editing->{if(title!=draftTitle||members!=draftMembers)discard=true else finishEdit()}
            manage->{manage=false;manageQuery=""}
            detail!=null->showDetail(null)
            else->onBack()
        }
    }
    BackHandler{back()}
    if(editing){
        val canSave=metadata.validLabel(title,oldTitle)
        val candidates=filterPeople(entries.filter{it.system==null},memberQuery,"All",metadata::groups)
        val liveIds=entries.filter{it.system==null}.mapTo(mutableSetOf()){it.person.id}
        PeopleToolPage(if(oldTitle==null)"Create New Label"else"Edit label","Private Grapsee contacts",p,::back,"label-editor-page",
            action={TextButton(enabled=canSave,onClick=::saveEdit){Text("Save label",color=if(canSave)p.cobalt else p.muted)}}){
            item{H("LABEL DETAILS",p)}
            item{Card(p){
                Column(Modifier.padding(12.dp)){
                    OutlinedTextField(title,{title=it.take(80)},label={Text("Label name")},singleLine=true,modifier=Modifier.fillMaxWidth())
                    if(title.isNotBlank()&&!canSave)Text("Choose a unique name that is not reserved.",color=MaterialTheme.colorScheme.error,fontSize=12.sp,modifier=Modifier.padding(top=7.dp))
                    if(oldTitle!=null)TextButton(onClick={focus.clearFocus();remove=true}){Text("Remove label",color=MaterialTheme.colorScheme.error)}
                }
            }}
            item{H("MEMBERS (${members.count{it in liveIds}} selected)",p)}
            item{Input(memberQuery,{memberQuery=it},"Find contact",p,Modifier.fillMaxWidth())}
            if(candidates.isEmpty())item{Card(p){Text("No matching private contacts.",Modifier.padding(14.dp),fontSize=13.sp,color=p.muted)}}
            else items(candidates,key={e->"label-member:"+e.person.id}){e->Card(p){
                val checked=e.person.id in members
                Row(Modifier.fillMaxWidth().heightIn(min=54.dp).toggleable(checked,role=Role.Checkbox,onValueChange={yes->
                    members=if(yes)members+e.person.id else members-e.person.id
                }).padding(horizontal=4.dp,vertical=5.dp),verticalAlignment=Alignment.CenterVertically){
                    Checkbox(checked,onCheckedChange=null)
                    HomeAvatar(e,p,32);Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)){
                        Text(e.person.name,color=p.ink,fontSize=14.sp,fontWeight=FontWeight.Medium)
                        Text(chooserCaption(e,cues[e.person.id],metadata.groups(e)),color=p.muted,fontSize=12.sp)
                    }
                }
            }}
            item{Text("Saving changes only this private label. Contacts themselves remain unchanged.",color=p.muted,fontSize=12.sp)}
        }
        if(discard)TactileSheet("Discard label changes?",p,{discard=false}){
            Text("Your unsaved changes will be lost. Saved labels and contacts stay unchanged.",color=p.muted,fontSize=13.sp)
            Button(onClick={discard=false;finishEdit()},modifier=Modifier.fillMaxWidth()){Text("Discard changes")}
        }
        if(conflict)TactileSheet("Label changed",p,{conflict=false}){
            Text("The saved label changed while this page was open. Reopen it before saving or removing it.",color=p.muted,fontSize=13.sp)
            Button(onClick={conflict=false;finishEdit()},modifier=Modifier.fillMaxWidth()){Text("Return to labels")}
        }
        if(remove)TactileSheet("Remove label?",p,{remove=false}){
            Text("Only the label will be removed. Contacts stay unchanged.",color=p.ink,fontSize=14.sp)
            Button(onClick={
                val old=oldTitle;remove=false
                if(old!=null&&metadata.labels[old]==draftMembers){
                    metadata.removeLabel(old)
                    if(detail==groupLabelKey(old))showDetail(null)
                    finishEdit()
                }else conflict=true
            },modifier=Modifier.fillMaxWidth()){Text("Remove label")}
        }
        return
    }
    if(manage){
        val filtered=allLabels.filter{peopleTextMatches(it,manageQuery)}
        PeopleToolPage("Manage labels",if(isDevice)"Device contacts · read-only"else"Private Grapsee contacts",p,::back,"label-manager-page"){
            if(isDevice)item{Card(p){Text("Device groups are read-only. Labels with the same display name are listed together. Switch to your private Grapsee address book in Contacts settings to edit app labels.",Modifier.padding(14.dp),fontSize=14.sp,color=p.muted)}}
            else item{Card(p){ToolChoice("plus","New Label","Create a private contact label",p){beginEdit(null)}}}
            item{H("LABELS (${allLabels.size})",p)}
            item{Input(manageQuery,{manageQuery=it},"Find label",p,Modifier.fillMaxWidth())}
            if(filtered.isEmpty())item{Card(p){Text("No matching labels.",Modifier.padding(14.dp),fontSize=13.sp,color=p.muted)}}
            else items(filtered,key={name->name}){name->Card(p){
                ToolChoice("tag",name,"${membersOf(groupLabelKey(name)).size} members",p){
                    if(isDevice){showDetail(groupLabelKey(name));manage=false;manageQuery=""}
                    else beginEdit(name)
                }
            }}
        }
        return
    }
    Column(Modifier.fillMaxSize().background(p.canvas)){
        Spacer(Modifier.height(24.dp))
        Row(Modifier.fillMaxWidth().padding(end=12.dp),verticalAlignment=Alignment.CenterVertically){
            IconTap("back","Back",p.ink,action=::back)
            Column(Modifier.weight(1f)){Text(detail?.let(::displayGroup)?:"Groups & Labels",fontSize=20.sp,fontWeight=FontWeight.SemiBold,color=p.ink)
                Text((if(detail==null)"${allLabels.size} labels • ${entries.size} contacts"else"${membersOf(detail!!).size} contacts")+" • "+(if(isDevice)"Device"else"Private"),fontSize=12.sp,color=p.muted)}
            IconTap(if(detail==null)"plus"else"edit",if(detail==null){if(isDevice)"Create label · private source only"else"Create label"}else"Edit label",p.ink,enabled=!isDevice&&(detail==null||detail?.startsWith("label:")==true)){beginEdit(detail?.let(::groupTitle))}
            IconTap("search","Search groups",p.ink){search=!search;if(!search){query="";closeKeyboard()}else viewport.focusSearch=true}
        }
        if(search){Spacer(Modifier.height(8.dp));Input(query,{query=it},if(detail==null)"Search labels"else"Search members",p,Modifier.fillMaxWidth().padding(horizontal=15.dp),viewport.focusSearch,{closeKeyboard()})}
        Spacer(Modifier.height(18.dp))
        if(detail!=null){
            val list=filterPeople(membersOf(detail!!),query,"All",metadata::groups)
            LazyColumn(Modifier.weight(1f),state=detailScroll,contentPadding=PaddingValues(bottom=16.dp)){
                item{H("MEMBERS (${list.size})",p,Modifier.padding(horizontal=15.dp));Spacer(Modifier.height(8.dp))}
                Rows(list,p,metadata,identityEntries=entries,open=::select,communicate=::useNumber)
            }
        }else LazyColumn(Modifier.weight(1f),state=groupsScroll,contentPadding=PaddingValues(bottom=16.dp)){
            item {
                LazyRow(contentPadding=PaddingValues(horizontal=15.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    item{Box(Modifier.clip(RoundedCornerShape(18.dp)).background(p.pill).padding(horizontal=12.dp,vertical=6.dp)){
                        Text(if(isDevice)"Device contacts (${entries.size})"else"Private Grapsee (${entries.size})",color=p.cobalt,fontSize=12.sp,fontWeight=FontWeight.Medium)
                    }}
                }
                if(isDevice&&entries.any{it.system?.groupsKnown==false})Text("Some device group memberships could not be read. They are not counted as unlabeled.",fontSize=12.sp,color=p.muted,modifier=Modifier.padding(horizontal=15.dp,vertical=7.dp))
                Spacer(Modifier.height(18.dp));H("FEATURED GROUPS",p,Modifier.padding(horizontal=15.dp));Spacer(Modifier.height(8.dp))
                // At the reference width, keep two editorial cards. At AX
                // scale or compact width use one full card, and do not stretch
                // the mobile reference into sprawling tablet-width columns.
                BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal=15.dp)){
                    val scale=LocalDensity.current.fontScale
                    val columns=if(maxWidth<310.dp||scale>1.2f)1 else 2
                    val gridWidth=minOf(maxWidth,if(columns==2)420.dp else 440.dp)
                    val visibleFeatured=featured.filter{peopleTextMatches(it,query)}.filter{name->
                        !isDevice||name=="Favorites"||allLabels.any{labelComparisonKey(it)==labelComparisonKey(name)}
                    }
                    Column(Modifier.width(gridWidth).align(Alignment.Center),verticalArrangement=Arrangement.spacedBy(10.dp)){
                        if(visibleFeatured.isEmpty())Text("No matching featured groups.",color=p.muted,fontSize=12.sp,modifier=Modifier.padding(vertical=4.dp))
                        visibleFeatured.chunked(columns).forEach{pair->
                            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)){
                                pair.forEach{name->
                                    val key=featuredKey(name);val list=membersOf(key);val icon=when(name){"Family"->"home";"Work"->"briefcase";"Favorites"->"star-fill";else->"school"}
                                    val exists=name=="Favorites"||allLabels.any{labelComparisonKey(it)==labelComparisonKey(name)}
                                    Column(Modifier.weight(1f)){
                                        Card(p){
                                            Row(Modifier.fillMaxWidth().heightIn(min=48.dp).clickable(role=Role.Button){
                                                when{
                                                    name=="Favorites"->onOpenFavorites()
                                                    !exists&&!isDevice->beginEdit(name)
                                                    else->showDetail(key)
                                                }
                                            }.padding(9.dp),verticalAlignment=Alignment.CenterVertically){
                                                val dark=contactsDarkTheme()
                                                val badge=when(name){"Favorites"->gold.copy(alpha=.18f);"Friends"->if(dark)Color(0xff34334e)else Color(0xffe9ddf7);"Family"->if(dark)p.pill else Color(0xffdbeaf8);else->if(dark)p.pill else Color(0xffe0e5fb)}
                                                val accent=when(name){"Favorites"->gold;"Friends"->if(dark)Color(0xffc3a2f3)else Color(0xff8450b9);else->p.cobalt}
                                                Box(Modifier.size(27.dp).clip(CircleShape).background(badge),contentAlignment=Alignment.Center){Glyph(icon,accent,18)}
                                                Spacer(Modifier.width(7.dp));Column(Modifier.weight(1f)){
                                                    Text(name,fontSize=14.sp,fontWeight=FontWeight.SemiBold,color=p.ink)
                                                    Text(if(exists)"${list.size} contacts"else"Create label",fontSize=11.sp,color=if(exists)p.muted else p.cobalt)
                                                }
                                                if(list.isNotEmpty()&&scale<=1.2f)Row(horizontalArrangement=Arrangement.spacedBy((-6).dp)){
                                                    list.take(3).forEach{member->Box(Modifier.size(18.dp).clip(CircleShape).background(p.row).padding(1.dp)){HomeAvatar(member,p,16)}}
                                                }
                                                Glyph(if(exists)"chevron"else"plus",p.muted,14)
                                            }
                                        }
                                    }
                                }
                                if(columns==2&&pair.size==1)Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                val featuredKeys=featured.map(::featuredKey).toSet()
                val shown=allLabels.map(::groupLabelKey).filter{it !in featuredKeys}.filter{peopleTextMatches(displayGroup(it),query)}+
                    listOf(GROUP_UNLABELED).filter{peopleTextMatches(displayGroup(it),query)}
                H("ALL LABELS & LISTS (${shown.size})",p,Modifier.padding(horizontal=15.dp));Spacer(Modifier.height(8.dp))
                Card(p,Modifier.padding(horizontal=15.dp)){
                    if(shown.isEmpty())Text("No matching labels.",Modifier.padding(14.dp),fontSize=13.sp,color=p.muted)
                    shown.forEachIndexed{i,key->
                        val name=displayGroup(key)
                        BoxWithConstraints(Modifier.fillMaxWidth().heightIn(min=48.dp).clickable(role=Role.Button){showDetail(key)}.padding(horizontal=13.dp,vertical=5.dp),contentAlignment=Alignment.CenterStart){
                            val inline=maxWidth>=280.dp&&LocalDensity.current.fontScale<=1.2f
                            val count=membersOf(key).size
                            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                                Glyph("tag",p.ink,19);Spacer(Modifier.width(10.dp));Column(Modifier.weight(1f)){Text(name,fontSize=14.sp,fontWeight=FontWeight.SemiBold,color=p.ink);Text("$count ${if(key==GROUP_UNLABELED)"contacts without any label"else"members"}",fontSize=12.sp,color=p.muted)}
                                if(inline){Text(count.toString(),fontSize=13.sp,color=p.muted);Spacer(Modifier.width(5.dp))}
                                Glyph("chevron",p.muted,16)
                            }
                        }
                        if(i<shown.lastIndex)HorizontalDivider(Modifier.padding(start=44.dp),color=p.rule)
                    }
                }
                Spacer(Modifier.height(16.dp));H("ACTIONS",p,Modifier.padding(horizontal=15.dp));Spacer(Modifier.height(8.dp))
                Card(p,Modifier.padding(horizontal=15.dp)){
                    if(!isDevice){
                        ToolChoice("plus","Create New Label","Organize contacts into custom lists",p){beginEdit(null)}
                        HorizontalDivider(Modifier.padding(start=40.dp),thickness=.7.dp,color=p.rule)
                    }
                    ToolChoice("settings","Manage Labels & Group Rules",if(isDevice)"Device groups are read-only"else"Rename, remove or assign label members",p){manage=true}
                }
            }
        }
    }
}
