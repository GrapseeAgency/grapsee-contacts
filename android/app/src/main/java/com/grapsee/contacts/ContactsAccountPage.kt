package com.grapsee.contacts

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal enum class ContactsTheme(val label:String) {
    System("Follow device"),Light("Light"),Dark("Dark");
    fun dark(systemDark:Boolean)=when(this){System->systemDark;Light->false;Dark->true}
    companion object { fun fromStored(raw:String?)=entries.firstOrNull{it.name==raw}?:System }
}
internal class ContactsPreferences(context:Context) {
    private val saved=context.getSharedPreferences("contacts-display-v1",Context.MODE_PRIVATE)
    var theme by mutableStateOf(ContactsTheme.fromStored(saved.getString("theme",null)))
        private set
    var homeDescending by mutableStateOf(saved.getBoolean("home-descending",false))
        private set
    var showHomeFavorites by mutableStateOf(saved.getBoolean("home-favorites",true))
        private set
    fun chooseTheme(value:ContactsTheme){theme=value;saved.edit().putString("theme",value.name).apply()}
    fun sortDescending(value:Boolean){homeDescending=value;saved.edit().putBoolean("home-descending",value).apply()}
    fun showFavorites(value:Boolean){showHomeFavorites=value;saved.edit().putBoolean("home-favorites",value).apply()}
}
internal val LocalContactsDark=staticCompositionLocalOf<Boolean?>{null}
@Composable internal fun contactsDarkTheme()=LocalContactsDark.current?:isSystemInDarkTheme()

internal val accountRoutes=setOf("account","general","appearance","sources","privacy","account-info","help","card-picker","manage")

/** Calendar-derived full-page account hierarchy. Each row leads to a real Contacts workflow. */
@Composable internal fun ContactsAccountPage(
    page:String,vm:BookModel,entries:List<Entry>,myCard:Entry?,metadata:PeopleMetadata,
    navigate:(String)->Unit,back:()->Unit,connectDevice:()->Unit,disconnectDevice:()->Unit,
    permissionSettings:()->Unit,displaySettings:()->Unit,openDeviceContacts:()->Unit,
    selectCard:(Entry)->Unit,clearCard:()->Unit,createPerson:()->Unit,
) {
    val p=homeColors()
    val prefs=vm.preferences
    val device=vm.device
    val context=LocalContext.current
    val version=remember(context){runCatching{context.packageManager.getPackageInfo(context.packageName,0).versionName}.getOrNull()}
    val title=when(page){
        "general"->"Contacts General Settings"
        "appearance"->"Appearance & Accessibility"
        "sources"->"Contact Sources & Access"
        "privacy"->"Data & Privacy"
        "account-info"->"Grapsee Account"
        "help"->"Help & About"
        "card-picker"->"Choose My Card"
        "manage"->"Fix & Manage"
        else->"Account & Settings"
    }
    val sourceText=if(device.enabled)"Device contacts · read-only" else "Private address book"
    Column(Modifier.fillMaxSize().background(p.canvas).testTag("contacts-page-$page")) {
        AccountHeader(title,p,back,if(page=="account"){ { navigate("help") } }else null)
        HorizontalDivider(thickness=.7.dp,color=p.rule)
        Box(Modifier.fillMaxWidth().weight(1f).background(accountBody(p)),contentAlignment=Alignment.TopCenter) {
          if(page=="card-picker"){
            Column(Modifier.widthIn(max=560.dp).fillMaxSize()) {
                MyCardPicker(entries,myCard,metadata,p,device,vm.readable,selectCard,clearCard,createPerson,{navigate("sources")})
            }
          } else Column(Modifier.widthIn(max=560.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=12.dp,vertical=13.dp),
            verticalArrangement=Arrangement.spacedBy(15.dp)) {
            when(page){
                "account"->{
                    AccountSurface(p) {
                      Column(Modifier.fillMaxWidth().padding(12.dp),verticalArrangement=Arrangement.spacedBy(11.dp)) {
                        Row(verticalAlignment=Alignment.Top) {
                            Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(p.pill),contentAlignment=Alignment.Center) {
                                if(myCard!=null) HomeAvatar(myCard,p,34) else Glyph("person",p.cobalt,22)
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){
                                Text(myCard?.person?.name?:"Guest · Local Contacts",fontSize=15.sp,lineHeight=19.sp,fontWeight=FontWeight.SemiBold,color=p.ink)
                                Text(if(myCard!=null)"My Card · $sourceText · No account connected" else "Your address book works on this device without signing in. Choose My Card to identify yourself.",
                                    fontSize=12.sp,lineHeight=17.sp,color=p.muted)
                            }
                        }
                        Box(Modifier.fillMaxWidth().heightIn(min=47.dp).clip(RoundedCornerShape(9.dp))
                            .background(Color(0xff2a5feb)).clickable(role=Role.Button){navigate(if(myCard==null)"card-picker"else"card")}
                            .padding(horizontal=10.dp,vertical=8.dp),contentAlignment=Alignment.Center){
                            Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(2.dp)) {
                                Row(verticalAlignment=Alignment.CenterVertically){
                                    Glyph("person",Color.White,15);Spacer(Modifier.width(6.dp))
                                    Text(if(myCard==null)"Set up My Card" else "View My Card",Modifier.weight(1f,fill=false),color=Color.White,fontWeight=FontWeight.SemiBold,fontSize=13.5.sp,lineHeight=18.sp,textAlign=TextAlign.Center)
                                }
                                Text("Local profile · No sign-in required",fontSize=11.sp,lineHeight=14.sp,color=Color.White,textAlign=TextAlign.Center)
                            }
                        }
                        Text(if(myCard==null)"Manage contact source" else "Choose another My Card",
                            modifier=Modifier.fillMaxWidth().heightIn(min=40.dp).clickable(role=Role.Button){navigate(if(myCard==null)"sources"else"card-picker")}.padding(horizontal=6.dp,vertical=7.dp),
                            textAlign=TextAlign.Center,fontSize=12.sp,lineHeight=16.sp,fontWeight=FontWeight.Medium,color=p.cobalt)
                      }
                    }
                    AccountSection("CONTACTS SETTINGS",p) {
                        AccountRow("settings","Contacts General Settings","Sort order and Home preferences","Manage app preferences",p){navigate("general")}
                        AccountLine(p)
                        AccountRow("groups","Groups & Labels","Organize private contact labels or browse device labels",null,p){navigate("groups")}
                        AccountLine(p)
                        AccountRow("palette","Appearance & Accessibility","Theme and system text accessibility",prefs.theme.label,p){navigate("appearance")}
                        AccountLine(p)
                        AccountRow("star","Favorites & Speed Dial","Favorites and up to six pinned contacts",null,p){navigate("favorites")}
                        AccountLine(p)
                        AccountRow("contacts","Contact Sources & Access","Choose your local or device address book",sourceText,p){navigate("sources")}
                        AccountLine(p)
                        AccountRow("manage","Fix & Manage","Duplicates, backups and recently deleted contacts",null,p){navigate("manage")}
                    }
                    AccountSection("GRAPSEE ACCOUNT",p) {
                        AccountRow("cloud-off","Account connection","Contacts is local-first; account sync is not available","Not connected",p){navigate("account-info")}
                    }
                    AccountSection("DATA & PRIVACY",p) {
                        AccountRow("shield","Local-First Policy","Personal data stays on your device","Manage privacy",p){navigate("privacy")}
                        AccountLine(p)
                        AccountRow("export","Import, Export & Backup","User-selected files and local contact snapshots","Manage files",p){navigate("import")}
                    }
                    AccountFooter("Local-First Privacy · Contacts works without an account. Device access and file transfers are always optional.",p)
                    version?.let{Text("Grapsee Contacts · $it",Modifier.fillMaxWidth().testTag("contacts-account-build-version"),fontSize=10.5.sp,color=p.muted,textAlign=TextAlign.Center)}
                }
                "general"->{
                    AccountSection("DIRECTORY",p) {
                        AccountChoice("Sort A–Z","Show names in ascending order on Contacts Home",!prefs.homeDescending,p){prefs.sortDescending(false)}
                        AccountLine(p)
                        AccountChoice("Sort Z–A","Show names in descending order on Contacts Home",prefs.homeDescending,p){prefs.sortDescending(true)}
                    }
                    AccountSection("CONTACTS HOME",p) {
                        Row(Modifier.fillMaxWidth().heightIn(min=48.dp).toggleable(value=prefs.showHomeFavorites,role=Role.Switch,onValueChange=prefs::showFavorites)
                            .padding(horizontal=11.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)){
                                Text("Show Favorites strip",fontSize=12.8.sp,fontWeight=FontWeight.SemiBold,color=p.ink)
                                Text("Favorites remain available in their own tab.",fontSize=11.sp,lineHeight=15.sp,color=p.muted)
                            }
                            AccountToggle(prefs.showHomeFavorites,p)
                        }
                    }
                    AccountSection("ADDRESS BOOK",p) {
                        AccountRow("contacts","Contact Sources & Access","Choose the contacts shown on Home",sourceText,p){navigate("sources")}
                        AccountLine(p)
                        AccountRow("groups","Groups & Labels","Organize your directory",null,p){navigate("groups")}
                    }
                }
                "appearance"->{
                    AccountSection("THEME",p) {
                        ContactsTheme.entries.forEachIndexed{index,value->
                            if(index>0)AccountLine(p)
                            AccountChoice(value.label,when(value){ContactsTheme.System->"Follow the system light or dark appearance";ContactsTheme.Light->"Warm paper surfaces and cobalt accent";ContactsTheme.Dark->"Cool charcoal and navy surfaces"},prefs.theme==value,p){prefs.chooseTheme(value)}
                        }
                    }
                    AccountSection("ACCESSIBILITY",p) {
                        AccountRow("sliders","Device display settings","Contacts respects your Android font size and display scaling","Open system settings",p,displaySettings)
                    }
                    AccountFooter("Your chosen theme applies throughout Contacts, including details, editors and app-controlled overlays.",p)
                }
                "sources"->{
                    AccountSurface(p){
                        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
                            Text(sourceText,fontWeight=FontWeight.SemiBold,fontSize=14.sp,color=p.ink)
                            Text(if(device.enabled) "Device contacts replace the visible directory while connected. Nothing is copied into the private book." else "Contacts created here stay in your private address book. Connect device contacts only if you want to view them.",
                                fontSize=12.sp,lineHeight=17.sp,color=p.muted)
                            if(device.busy)LinearProgressIndicator(Modifier.fillMaxWidth(),color=p.cobalt)
                            if(device.enabled&&!device.busy)Text("${device.directory.people.size} available device contacts",fontSize=12.sp,color=p.ink)
                            device.error?.let{Text(it,fontSize=12.sp,color=p.muted)}
                        }
                    }
                    AccountSection("ADDRESS BOOK SOURCE",p) {
                        AccountChoice("Private Grapsee contacts",if(vm.readable)"${vm.rows.size} private contacts · Local to this app" else "Private book is not available",!device.enabled,p){if(device.enabled)disconnectDevice()}
                        AccountLine(p)
                        AccountChoice("Device contacts","Optional system read permission; edits happen in Android's contact editor",device.enabled,p){if(!device.enabled)connectDevice()}
                    }
                    AccountSection("DEVICE ACCESS",p) {
                        AccountRow("settings","App permission settings","Android controls device contacts and microphone permissions","Open settings",p,permissionSettings)
                        if(device.enabled){
                            AccountLine(p)
                            AccountRow("refresh","Refresh device contacts","Reload the current authorized directory",null,p){if(device.canUseDevice())device.reload()}
                            AccountLine(p)
                            AccountRow("contacts","Open device contacts","Manage device contacts using your system contact app",null,p,openDeviceContacts)
                        }
                    }
                    AccountFooter("Switching to private contacts stops and clears Grapsee's device directory. Android's permission itself remains under your control.",p)
                }
                "privacy"->{
                    AccountSurface(p){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(7.dp)){
                        Text("Local-First Privacy",fontSize=14.sp,fontWeight=FontWeight.SemiBold,color=p.ink)
                        Text("Private contacts are stored inside this app. Device records are displayed only when allowed and remain separate. This app has no contact sync or account networking.",fontSize=12.sp,lineHeight=17.sp,color=p.muted)
                        Text("File exports may contain personal details. Choose the destination and recipients yourself. A local snapshot is not an external recovery copy.",fontSize=12.sp,lineHeight=17.sp,color=p.muted)
                    }}
                    AccountSection("CONTROL YOUR DATA",p) {
                        AccountRow("contacts","Contact Sources & Access","Turn optional device access on or off",sourceText,p){navigate("sources")}
                        AccountLine(p)
                        AccountRow("settings","System app permissions","Review contact and microphone permission",null,p,permissionSettings)
                        AccountLine(p)
                        AccountRow("export","Import, Export & Backup","Choose an external file or private local snapshot",null,p){navigate("import")}
                        AccountLine(p)
                        AccountRow("trash","Recently Deleted","Recover private contacts before the 30-day expiry",null,p){navigate("trash")}
                    }
                }
                "account-info"->{
                    AccountSurface(p){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                        Text("Guest · Local Contacts",fontSize=16.sp,fontWeight=FontWeight.SemiBold,color=p.ink)
                        Text("No Grapsee account is linked. Contacts works offline and does not require a GrapMail sign-in. Account connection and cross-device synchronization are not available in this version.",fontSize=13.sp,lineHeight=19.sp,color=p.muted)
                        AccountRow("person","My Card","A contact you explicitly choose for your local profile",null,p){navigate("card-picker")}
                    }}
                    AccountFooter("No account or network permission is requested from this page.",p)
                }
                "manage"->{
                    AccountSection("CONTACT MANAGEMENT",p){
                        AccountRow("merge","Merge & Fix Duplicates","Review compatible private contact records",null,p){navigate("duplicates")}
                        AccountLine(p)
                        AccountRow("export","Import, Export & Backup","Transfer private contacts using user-selected files",null,p){navigate("import")}
                        AccountLine(p)
                        AccountRow("trash","Recently Deleted","Recover or permanently remove private records","${LocalManagement.activeTrash(vm.trash).size} items",p){navigate("trash")}
                    }
                    AccountFooter("Management tools operate on the private address book, not your device address book.",p)
                }
                "help"->{
                    AccountSection("USING CONTACTS",p) {
                        AccountRow("contacts","How contact access works","Private entries and device records stay separate",null,p){navigate("sources")}
                        AccountLine(p)
                        AccountRow("person","My Card","Choose your own contact, no identity verification implied",null,p){navigate("card-picker")}
                        AccountLine(p)
                        AccountRow("shield","Privacy and backups","Understand storage, recovery and exports",null,p){navigate("privacy")}
                    }
                    AccountSurface(p){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                        Text("Grapsee Contacts",fontSize=14.sp,fontWeight=FontWeight.SemiBold,color=p.ink)
                        version?.let{Text("Version $it",fontSize=12.sp,color=p.muted,modifier=Modifier.testTag("contacts-build-version"))}
                        Text("A local-first address book. Calling, messaging and email open your chosen system applications. Some features depend on those apps and system access.",fontSize=12.sp,lineHeight=17.sp,color=p.muted)
                    }}
                }
            }
          }
        }
    }
}

@Composable private fun accountBody(p:HomeColors)=if(contactsDarkTheme())p.row else p.canvas
@Composable private fun accountCard(p:HomeColors)=if(contactsDarkTheme())p.card else p.row

@Composable private fun AccountHeader(title:String,p:HomeColors,back:()->Unit,help:(()->Unit)?) {
    Row(Modifier.fillMaxWidth().heightIn(min=56.dp).padding(horizontal=5.dp),verticalAlignment=Alignment.CenterVertically){
        AccountIcon("back","Back",p,back)
        Text(title,Modifier.weight(1f).semantics{heading()},fontSize=19.sp,lineHeight=24.sp,fontWeight=FontWeight.SemiBold,color=p.ink)
        if(help!=null)AccountIcon("help","Help & About",p,help)else Spacer(Modifier.width(12.dp))
    }
}
@Composable private fun AccountIcon(icon:String,label:String,p:HomeColors,action:()->Unit) {
    Box(Modifier.size(44.dp).clip(RoundedCornerShape(9.dp)).clickable(role=Role.Button,onClick=action)
        .semantics{contentDescription=label},contentAlignment=Alignment.Center){Glyph(icon,p.muted,19)}
}
@Composable private fun AccountSurface(p:HomeColors,content:@Composable ColumnScope.()->Unit) {
    val shape=RoundedCornerShape(12.dp)
    Column(Modifier.fillMaxWidth().shadow(1.dp,shape).clip(shape).background(accountCard(p)).border(.7.dp,p.rule,shape),content=content)
}
@Composable private fun AccountSection(title:String,p:HomeColors,content:@Composable ColumnScope.()->Unit) {
    Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
        Text(title,fontSize=10.5.sp,lineHeight=14.sp,color=p.muted,modifier=Modifier.padding(start=1.dp).semantics{heading()})
        AccountSurface(p,content)
    }
}
@Composable private fun AccountLine(p:HomeColors) = HorizontalDivider(Modifier.padding(start=10.dp),thickness=.55.dp,color=p.rule)
@Composable private fun AccountRow(icon:String,title:String,subtitle:String,value:String?,p:HomeColors,action:()->Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().heightIn(min=48.dp).clickable(role=Role.Button,onClick=action).padding(horizontal=10.dp,vertical=6.dp)){
        val availableWidth=maxWidth
        val inline=availableWidth>=305.dp&&LocalDensity.current.fontScale<=1.15f
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            Glyph(icon,p.muted,16);Spacer(Modifier.width(7.dp))
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)){
                Text(title,fontSize=12.8.sp,lineHeight=17.sp,fontWeight=FontWeight.SemiBold,color=p.ink)
                Text(subtitle,fontSize=11.sp,lineHeight=15.sp,color=p.muted)
                if(!inline&&!value.isNullOrEmpty())Text(value,fontSize=11.sp,lineHeight=15.sp,color=p.cobalt)
            }
            if(inline&&!value.isNullOrEmpty()){
                Spacer(Modifier.width(5.dp))
                Text(value,fontSize=11.5.sp,lineHeight=15.sp,color=p.muted,textAlign=TextAlign.End,modifier=Modifier.widthIn(max=availableWidth*.37f))
            }
            Spacer(Modifier.width(5.dp));Glyph("chevron",p.muted,12)
        }
    }
}
@Composable private fun AccountChoice(title:String,subtitle:String,chosen:Boolean,p:HomeColors,action:()->Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min=48.dp).selectable(selected=chosen,role=Role.RadioButton,onClick=action)
        .padding(horizontal=11.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically){
        Column(Modifier.weight(1f)){
            Text(title,fontSize=13.sp,fontWeight=FontWeight.SemiBold,color=p.ink)
            Text(subtitle,fontSize=11.sp,lineHeight=15.sp,color=p.muted)
        }
        Box(Modifier.size(20.dp).clip(CircleShape).border(1.4.dp,if(chosen)p.cobalt else p.muted,CircleShape),contentAlignment=Alignment.Center){
            if(chosen)Box(Modifier.size(10.dp).clip(CircleShape).background(p.cobalt))
        }
    }
}
@Composable private fun AccountToggle(checked:Boolean,p:HomeColors){
    // Visual track and knob follow the Calendar reference; row owns the full 48dp+ touch target and switch semantics.
    val off=if(contactsDarkTheme())Color(0xff535966)else Color(0xffd1cec6)
    Box(Modifier.width(46.dp).height(25.dp).clip(RoundedCornerShape(14.dp)).background(if(checked)Color(0xff215dd5)else off)
        .padding(3.dp),contentAlignment=if(checked)Alignment.CenterEnd else Alignment.CenterStart){
        Box(Modifier.size(19.dp).shadow(1.dp,CircleShape).clip(CircleShape).background(Color(0xfffdfcf8)))
    }
}
@Composable private fun AccountFooter(message:String,p:HomeColors) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(accountCard(p)).border(.7.dp,p.rule,RoundedCornerShape(12.dp)).padding(horizontal=10.dp,vertical=9.dp),
        verticalAlignment=Alignment.Top){
        Glyph("shield",p.cobalt,15);Spacer(Modifier.width(8.dp))
        Text(message,fontSize=11.sp,lineHeight=15.sp,color=p.muted)
    }
}

@Composable private fun ColumnScope.MyCardPicker(entries:List<Entry>,myCard:Entry?,metadata:PeopleMetadata,p:HomeColors,
    device:DeviceContactsState,readable:Boolean,select:(Entry)->Unit,clear:()->Unit,create:()->Unit,sources:()->Unit) {
    var query by remember(device.enabled,device.sessionGeneration){mutableStateOf("")}
    val cues=peopleCues(entries)
    val matches=filterPeople(entries,query,"All",metadata::groups)
    LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal=12.dp),contentPadding=PaddingValues(top=10.dp,bottom=16.dp),verticalArrangement=Arrangement.spacedBy(7.dp)){
        item{Column(verticalArrangement=Arrangement.spacedBy(7.dp)){
            Text(if(device.enabled)"Device contacts · read-only"else "Private Grapsee address book",fontSize=12.sp,fontWeight=FontWeight.SemiBold,color=p.ink)
            Text("Select your own contact. Contact information is not guessed or verified.",fontSize=12.sp,color=p.muted)
            OutlinedTextField(query,{query=it},singleLine=true,modifier=Modifier.fillMaxWidth().testTag("my-card-search"),
                label={Text("Find your contact")},leadingIcon={Glyph("search",p.muted,18)},shape=RoundedCornerShape(9.dp))
        }}
        if(myCard!=null)item{AccountSurface(p){AccountRow("close","Clear My Card","The contact itself is not deleted.",myCard.person.name,p,clear)}}
        if(device.enabled&&device.busy)item{LinearProgressIndicator(Modifier.fillMaxWidth(),color=p.cobalt)}
        if(!readable&&!device.enabled)item{Text("The private address book could not be opened.",color=p.muted)}
        if(matches.isEmpty())item{
            AccountSurface(p){
                Text(if(query.isBlank())"No contacts are available in this source."else"No matching contacts",Modifier.padding(12.dp),color=p.muted)
                if(query.isBlank()&&(device.enabled||readable)){AccountLine(p);AccountRow("plus","Add person","Create your contact first.",null,p,create)}
                AccountLine(p);AccountRow("contacts","Contact source","Choose another address book.",null,p,sources)
            }
        }
        items(matches,key={it.person.id}){entry->
            val current=myCard?.person?.id==entry.person.id
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(p.row).border(.7.dp,p.rule,RoundedCornerShape(10.dp))
                .clickable(role=Role.Button){select(entry)}.padding(10.dp),verticalAlignment=Alignment.CenterVertically){
                HomeAvatar(entry,p,35);Spacer(Modifier.width(9.dp))
                Column(Modifier.weight(1f)){
                    Text(entry.person.name,fontWeight=FontWeight.SemiBold,color=p.ink,fontSize=14.sp)
                    Text(chooserCaption(entry,cues[entry.person.id],entry.groups),color=p.muted,fontSize=12.sp)
                }
                Glyph(if(current)"check"else "chevron",if(current)p.cobalt else p.muted,17)
            }
        }
    }
}

/** The Home directory's actual filters, preserving its existing state when Back is pressed. */
@Composable internal fun ContactsHomeFilterPage(
    descending:Boolean,sort:(Boolean)->Unit,groups:List<Triple<String,String,Int>>,
    selectedGroup:String,selectGroup:(String)->Unit,back:()->Unit,browseGroups:()->Unit,
) {
    val p=homeColors()
    Column(Modifier.fillMaxSize().background(p.canvas).safeDrawingPadding().testTag("home-filters-page")) {
        AccountHeader("Sort & Filter",p,back,null)
        HorizontalDivider(thickness=.7.dp,color=p.rule)
        Box(Modifier.fillMaxWidth().weight(1f).background(accountBody(p)),contentAlignment=Alignment.TopCenter){
            LazyColumn(Modifier.widthIn(max=560.dp).fillMaxWidth(),contentPadding=PaddingValues(horizontal=12.dp,vertical=13.dp),
                verticalArrangement=Arrangement.spacedBy(15.dp)){
                item{AccountSection("SORT ORDER",p){
                    AccountChoice("Sort A–Z","Names in ascending order",!descending,p){sort(false)}
                    AccountLine(p)
                    AccountChoice("Sort Z–A","Names in descending order",descending,p){sort(true)}
                }}
                item{Text("FILTER CONTACTS",fontSize=10.5.sp,lineHeight=14.sp,color=p.muted,modifier=Modifier.semantics{heading()})}
                items(groups,key={it.first}){(key,name,count)->
                    AccountSurface(p){AccountChoice(name,"$count ${if(count==1)"contact"else"contacts"}",selectedGroup==key,p){selectGroup(key)}}
                }
                item{AccountSurface(p){AccountRow("groups","Browse Groups & Labels","Open the full groups directory",null,p,browseGroups)}}
                item{AccountFooter("Filters apply only to the currently selected contact source. No records are copied or changed.",p)}
            }
        }
        Box(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=9.dp),contentAlignment=Alignment.Center){
            Button(onClick=back,modifier=Modifier.widthIn(max=536.dp).fillMaxWidth().heightIn(min=45.dp),shape=RoundedCornerShape(9.dp),
                colors=ButtonDefaults.buttonColors(containerColor=Color(0xff2a5feb),contentColor=Color.White)){Text("Done",fontWeight=FontWeight.SemiBold)}
        }
    }
}
