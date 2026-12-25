"""Regenerate the single-target iOS project. No third-party Python dependencies."""
from pathlib import Path
from hashlib import sha1
import json
P=Path(__file__).resolve().parents[1]/'ios'/'GrapseeContacts.xcodeproj'
P.mkdir(exist_ok=True)
def ID(key):return sha1(key.encode()).hexdigest()[:24].upper()
def ref(k):return ID(k)
def q(s):return json.dumps(s)
objects={}
def obj(k,isa,body):objects[k]=f'{{ isa = {isa}; {body} }}'
def arr(items):return '('+''.join(ref(x)+', ' for x in items)+')'
def cfg(values):return '{ '+' '.join(k+' = '+q(v)+';' for k,v in values.items())+' }'
files={'app':('App/ContactsApp.swift','sourcecode.swift'),'data':('Sources/ContactsCore/Person.swift','sourcecode.swift'),'assets':('App/Assets.xcassets','folder.assetcatalog'),'privacy':('App/PrivacyInfo.xcprivacy','text.xml')}
for k,(p,typ) in files.items():
 obj(k,'PBXFileReference',f'lastKnownFileType = {typ}; path = {q(p)}; sourceTree = "<group>";')
 obj('b'+k,'PBXBuildFile',f'fileRef = {ref(k)};')
obj('product','PBXFileReference','explicitFileType = wrapper.application; path = GrapseeContacts.app; sourceTree = BUILT_PRODUCTS_DIR;')
obj('products','PBXGroup',f'children = {arr(["product"])}; name = Products; sourceTree = "<group>";')
obj('main','PBXGroup',f'children = {arr(list(files)+["products"])}; sourceTree = "<group>";')
for k,isa,fs in [('sources','PBXSourcesBuildPhase',['bapp','bdata']),('resources','PBXResourcesBuildPhase',['bassets','bprivacy']),('frameworks','PBXFrameworksBuildPhase',[])]:
 obj(k,isa,f'buildActionMask = 2147483647; files = {arr(fs)}; runOnlyForDeploymentPostprocessing = 0;')
for mode in ['Debug','Release']:
 proj=dict(SDKROOT='iphoneos',IPHONEOS_DEPLOYMENT_TARGET='16.0',SWIFT_VERSION='5.0',CLANG_ENABLE_MODULES='YES',SWIFT_OPTIMIZATION_LEVEL=('-Onone' if mode=='Debug' else '-O'))
 target=dict(PRODUCT_NAME='GrapseeContacts',PRODUCT_BUNDLE_IDENTIFIER='com.grapsee.contacts',TARGETED_DEVICE_FAMILY='1,2',SUPPORTED_PLATFORMS='iphoneos iphonesimulator',CURRENT_PROJECT_VERSION='1',MARKETING_VERSION='0.1.0',GENERATE_INFOPLIST_FILE='YES',INFOPLIST_KEY_CFBundleDisplayName='Grapsee Contacts',INFOPLIST_KEY_NSContactsUsageDescription='Show the device contacts you choose to share, read-only, alongside your local Grapsee address book. No contacts are copied or uploaded.',INFOPLIST_KEY_LSApplicationCategoryType='public.app-category.productivity',INFOPLIST_KEY_UILaunchScreen_Generation='YES',INFOPLIST_KEY_UIApplicationSceneManifest_Generation='YES',INFOPLIST_KEY_UISupportedInterfaceOrientations='UIInterfaceOrientationPortrait UIInterfaceOrientationLandscapeLeft UIInterfaceOrientationLandscapeRight',ASSETCATALOG_COMPILER_APPICON_NAME='AppIcon',ASSETCATALOG_COMPILER_GLOBAL_ACCENT_COLOR_NAME='AccentColor',CODE_SIGN_STYLE='Automatic')
 for scope,v in [('project',proj),('target',target)]:obj(scope+mode,'XCBuildConfiguration',f'buildSettings = {cfg(v)}; name = {mode};')
for scope in ['project','target']:obj(scope+'Configs','XCConfigurationList',f'buildConfigurations = {arr([scope+"Debug",scope+"Release"])}; defaultConfigurationIsVisible = 0; defaultConfigurationName = Release;')
obj('target','PBXNativeTarget',f'buildConfigurationList = {ref("targetConfigs")}; buildPhases = {arr(["sources","frameworks","resources"])}; buildRules = (); dependencies = (); name = GrapseeContacts; productName = GrapseeContacts; productReference = {ref("product")}; productType = "com.apple.product-type.application";')
obj('project','PBXProject',f'attributes = {{ LastUpgradeCheck = 1600; }}; buildConfigurationList = {ref("projectConfigs")}; compatibilityVersion = "Xcode 14.0"; developmentRegion = en; hasScannedForEncodings = 0; knownRegions = (en, Base); mainGroup = {ref("main")}; productRefGroup = {ref("products")}; projectDirPath = ""; projectRoot = ""; targets = {arr(["target","uiTarget"])};')
obj('uiFile','PBXFileReference','lastKnownFileType = sourcecode.swift; path = "UITests/PeopleJourneyUITests.swift"; sourceTree = "<group>";')
obj('uiBuild','PBXBuildFile',f'fileRef = {ref("uiFile")};')
obj('uiProduct','PBXFileReference','explicitFileType = wrapper.cfbundle; path = GrapseeContactsUITests.xctest; sourceTree = BUILT_PRODUCTS_DIR;')
obj('products','PBXGroup',f'children = {arr(["product","uiProduct"])}; name = Products; sourceTree = "<group>";')
obj('main','PBXGroup',f'children = {arr(list(files)+["uiFile","products"])}; sourceTree = "<group>";')
obj('uiSources','PBXSourcesBuildPhase',f'buildActionMask = 2147483647; files = {arr(["uiBuild"])}; runOnlyForDeploymentPostprocessing = 0;')
obj('uiFrameworks','PBXFrameworksBuildPhase','buildActionMask = 2147483647; files = (); runOnlyForDeploymentPostprocessing = 0;')
obj('uiProxy','PBXContainerItemProxy',f'containerPortal = {ref("project")}; proxyType = 1; remoteGlobalIDString = {ref("target")}; remoteInfo = GrapseeContacts;')
obj('uiDependency','PBXTargetDependency',f'target = {ref("target")}; targetProxy = {ref("uiProxy")};')
for mode in ['Debug','Release']:
 v=dict(PRODUCT_NAME='GrapseeContactsUITests',PRODUCT_BUNDLE_IDENTIFIER='com.grapsee.contacts.uitests',TEST_TARGET_NAME='GrapseeContacts',GENERATE_INFOPLIST_FILE='YES',CURRENT_PROJECT_VERSION='1',MARKETING_VERSION='0.1.0',TARGETED_DEVICE_FAMILY='1,2',SUPPORTED_PLATFORMS='iphoneos iphonesimulator',CODE_SIGN_STYLE='Automatic')
 obj('ui'+mode,'XCBuildConfiguration',f'buildSettings = {cfg(v)}; name = {mode};')
obj('uiConfigs','XCConfigurationList',f'buildConfigurations = {arr(["uiDebug","uiRelease"])}; defaultConfigurationIsVisible = 0; defaultConfigurationName = Release;')
obj('uiTarget','PBXNativeTarget',f'buildConfigurationList = {ref("uiConfigs")}; buildPhases = {arr(["uiSources","uiFrameworks"])}; buildRules = (); dependencies = {arr(["uiDependency"])}; name = GrapseeContactsUITests; productName = GrapseeContactsUITests; productReference = {ref("uiProduct")}; productType = "com.apple.product-type.bundle.ui-testing";')
(P/'project.pbxproj').write_text('// !$*UTF8*$!\n{\n archiveVersion = 1; classes = {}; objectVersion = 56;\n objects = {\n'+''.join('  '+ID(k)+' = '+v+';\n' for k,v in objects.items())+' };\n rootObject = '+ID('project')+';\n}\n')
d=P/'xcshareddata'/'xcschemes';d.mkdir(parents=True,exist_ok=True)
b=f'<BuildableReference BuildableIdentifier="primary" BlueprintIdentifier="{ref("target")}" BuildableName="GrapseeContacts.app" BlueprintName="GrapseeContacts" ReferencedContainer="container:GrapseeContacts.xcodeproj"/>'
(d/'GrapseeContacts.xcscheme').write_text(f'''<?xml version="1.0" encoding="UTF-8"?>
<Scheme LastUpgradeVersion="1600" version="1.7">
<BuildAction parallelizeBuildables="YES" buildImplicitDependencies="YES"><BuildActionEntries><BuildActionEntry buildForTesting="YES" buildForRunning="YES" buildForProfiling="YES" buildForArchiving="YES" buildForAnalyzing="YES">{b}</BuildActionEntry></BuildActionEntries></BuildAction>
<TestAction buildConfiguration="Debug" selectedDebuggerIdentifier="Xcode.DebuggerFoundation.Debugger.LLDB" selectedLauncherIdentifier="Xcode.DebuggerFoundation.Launcher.LLDB"><Testables><TestableReference skipped="NO"><BuildableReference BuildableIdentifier="primary" BlueprintIdentifier="{ref("uiTarget")}" BuildableName="GrapseeContactsUITests.xctest" BlueprintName="GrapseeContactsUITests" ReferencedContainer="container:GrapseeContacts.xcodeproj"/></TestableReference></Testables></TestAction>
<LaunchAction buildConfiguration="Debug" selectedDebuggerIdentifier="Xcode.DebuggerFoundation.Debugger.LLDB" selectedLauncherIdentifier="Xcode.DebuggerFoundation.Launcher.LLDB" launchStyle="0" useCustomWorkingDirectory="NO" ignoresPersistentStateOnLaunch="NO" debugDocumentVersioning="YES" allowLocationSimulation="YES"><BuildableProductRunnable runnableDebuggingMode="0">{b}</BuildableProductRunnable></LaunchAction>
<ProfileAction buildConfiguration="Release" shouldUseLaunchSchemeArgsEnv="YES" savedToolIdentifier="" useCustomWorkingDirectory="NO" debugDocumentVersioning="YES"><BuildableProductRunnable runnableDebuggingMode="0">{b}</BuildableProductRunnable></ProfileAction>
<AnalyzeAction buildConfiguration="Debug"/><ArchiveAction buildConfiguration="Release" revealArchiveInOrganizer="YES"/>
</Scheme>\n''')
