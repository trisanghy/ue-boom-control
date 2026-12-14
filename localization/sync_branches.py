#!/usr/bin/env python3
"""Port offline UI localization without merging unrelated application changes."""
import pathlib, re, sys, shutil, subprocess, tempfile, json

root = pathlib.Path(__file__).resolve().parents[1]
a = pathlib.Path("mobile/android/app/src/main/java/com/trisanghy/ueboomcontrol")
i = pathlib.Path("mobile/ios/Sources")
test = pathlib.Path("mobile/android/app/src/test/java/com/trisanghy/ueboomcontrol/UiLanguageTest.kt")
mac = pathlib.Path("ue-boom-control/Sources/Main.swift")
plist = pathlib.Path("ue-boom-control/Resources/Info.plist")
ab = pathlib.Path("mobile/android/app/build.gradle.kts")
ib = pathlib.Path("mobile/ios/project.yml")
catalog = pathlib.Path("localization/ui-core.psv")
kt = (root/a/"ExtraUiLanguage.kt").read_text()
swift = (root/i/"ExtraUILanguage.swift").read_text()
base_android = (root/a/"UiLanguage.kt").read_text()
base_ios = (root/i/"AppLanguage.swift").read_text()
base_test = (root/test).read_text()
rows = (root/catalog).read_text()
entries = [line.split("|") for line in rows.splitlines() if line]
assert len(entries) >= 175 and all(len(row)==6 and all(row) for row in entries)
assert len({row[0] for row in entries}) == len(entries)

def git(cwd, *args, capture=False):
    return subprocess.run(["git", "-C", str(cwd), *args], check=True, text=True, stdout=subprocess.PIPE if capture else None).stdout

def replace_once(s, old, new, label):
    if old not in s:
        raise ValueError("Missing " + label)
    return s.replace(old,new,1)

def bump_number(s, pattern):
    return re.sub(pattern, lambda m:m.group(1)+str(int(m.group(2))+1),s,count=1)

def patch_android(s):
    if "private fun languageCode()" not in s:
        anchor='    private val prefs by lazy { getSharedPreferences("boom",MODE_PRIVATE) }'
        s=replace_once(s,anchor,anchor+'''
    private fun languageCode()=UiLanguage.normalize(prefs.getString(UiLanguage.key,null))
    private fun ui(value:String)=UiLanguage.text(value,languageCode())
    private fun languageMenu(){
        showChoices("Ngôn ngữ ứng dụng",choices=UiLanguage.choices.map{(code,name)->
            Choice(name,selected=languageCode()==code){
                if(languageCode()!=code){
                    prefs.edit().putString(UiLanguage.key,code).apply()
                    val offset=settingsScroll?.scrollY ?: 0
                    settingsDialog?.dismiss()
                    render();settings(offset)
                }
            }
        })
    }''',"Android prefs")
        s=s.replace('this.text=text; textSize=size','this.text=ui(text); textSize=size')
        s=s.replace('this.text=text; isAllCaps=false','this.text=ui(text); isAllCaps=false')
        s=s.replace('if(view.text.toString()!=value)view.text=value','val translated=ui(value);if(view.text.toString()!=translated)view.text=translated')
        s=s.replace('if(::detail.isInitialized)detail.text=message','if(::detail.isInitialized)detail.text=ui(message)')
        s=s.replace('micStateLabel?.text=message','micStateLabel?.text=ui(message)')
        s=s.replace('.setTitle(heading).setView(scroll).setNegativeButton("Đóng",null)','.setTitle(ui(heading)).setView(scroll).setNegativeButton(ui("Đóng"),null)')
        s=s.replace('.setTitle("Cài đặt").setView(scroll).setPositiveButton("Xong",null)','.setTitle(ui("Cài đặt")).setView(scroll).setPositiveButton(ui("Xong"),null)')
        anchor='        val connection=settingsSection(box,"Kết nối")'
        s=replace_once(s,anchor,'''        val language=settingsSection(box,"Ngôn ngữ ứng dụng")
        settingAction(language,"Ngôn ngữ",UiLanguage.choices.first{it.first==languageCode()}.second){languageMenu()}
'''+anchor,"Android language setting")
    assert "UiLanguage.choices" in s and "languageMenu()" in s
    return s

def patch_kt(s):
    if "private fun english(" in s:
        return s
    s=re.sub(r'val choices=listOf\([^\n]+\)',"val choices=ExtraUiLanguage.choices",s,count=1)
    s=replace_once(s,'fun normalize(code:String?)=if(code=="vi")"vi" else "en"','fun normalize(code:String?)=choices.firstOrNull{it.first==code}?.first ?: "en"',"Android language normalization")
    return replace_once(s,'fun text(value:String,code:String?):String{','''fun text(value:String,code:String?):String {
        val selected=normalize(code)
        return if(selected=="vi")value else ExtraUiLanguage.text(english(value,"en"),selected)
    }
    private fun english(value:String,code:String?):String{''',"Android language routing")

def patch_ios(s):
    if "@AppStorage(AppLanguage.key)" not in s:
        anchor='    @AppStorage("speakerFinishID") private var finishID'
        if anchor not in s:
            raise ValueError("Missing iOS Home preference anchor")
        # Only presentation calls inside Home, never protocol/status state.
        pos=s.index(anchor)
        first,ui=s[:pos],s[pos:]
        ui=ui.replace('Text(title.uppercased())','Text(tr(title.uppercased()))')
        ui=ui.replace('Text(title).font(.subheadline','Text(tr(title)).font(.subheadline')
        ui=ui.replace('Text(detail).font(.caption)','Text(tr(detail)).font(.caption)')
        ui=ui.replace('Text(panel == .settings ? "Cài đặt" : panel == .appearance ? "20 giao diện loa" : panel == .devices ? "Chọn loa" : "Kích thước hình loa")','Text(tr(panel == .settings ? "Cài đặt" : panel == .appearance ? "20 giao diện loa" : panel == .devices ? "Chọn loa" : "Kích thước hình loa"))')
        # Literal UI strings without interpolation, escaping, or API identifiers.
        ui=re.sub(r'\b(Text|Button|Toggle|Label)\("([^"\\\n]+)"(?=[,)])',lambda m:m[1]+'(tr("'+m[2]+'")',ui)
        ui=replace_once(ui,'    private var settingsContent: some View {\n        VStack(spacing: 12) {','''    private var settingsContent: some View {
        VStack(spacing: 12) {
            section("Ngôn ngữ ứng dụng")
            card {
                Picker(tr("Ngôn ngữ"),selection:$appLanguage) {
                    ForEach(AppLanguage.choices,id: \.self) { code in Text(ExtraUILanguage.name(code)).tag(code) }
                }.pickerStyle(.menu)
            }''',"iOS settings")
        # Attach selected locale to the Home view and its sheets.
        ui=replace_once(ui,'        .persistentSystemOverlays(', '        .environment(\.locale, Locale(identifier: AppLanguage.normalize(appLanguage)))\n        .persistentSystemOverlays(',"iOS locale")
        s=first+'    @AppStorage(AppLanguage.key) private var appLanguage = "en"\n    private func tr(_ value: String) -> String { AppLanguage.text(value,appLanguage) }\n'+ui
    else:
        s=s.replace('Text("Tiếng Việt").tag("vi")\n                    Text("English").tag("en")','ForEach(AppLanguage.choices,id: \.self) { code in Text(ExtraUILanguage.name(code)).tag(code) }')
        s=s.replace('Locale(identifier: appLanguage == "vi" ? "vi_VN" : "en_US")','Locale(identifier: AppLanguage.normalize(appLanguage))')
    assert "ForEach(AppLanguage.choices" in s
    return s

def patch_app_language(s):
    if "private static func english(" in s: return s
    s=replace_once(s,'static let choices = ["vi", "en"]','static let choices = ExtraUILanguage.choices.map { $0.0 }',"iOS choices")
    s=replace_once(s,'static func normalize(_ code: String?) -> String { code == "vi" ? "vi" : "en" }','static func normalize(_ code: String?) -> String { ExtraUILanguage.normalize(code) }',"iOS normalization")
    return replace_once(s,'static func text(_ value: String, _ language: String? = nil) -> String {','''static func text(_ value: String, _ language: String? = nil) -> String {
        let selected = normalize(language ?? UserDefaults.standard.string(forKey:key))
        return selected == "vi" ? value : ExtraUILanguage.text(english(value,"en"),selected)
    }
    private static func english(_ value: String, _ language: String? = nil) -> String {''',"iOS route")

def patch_mac(s):
    if "\nenum ExtraUILanguage {" in s:
        # The catalog is appended after the complete preexisting app.
        start=s.index("\nenum ExtraUILanguage {")
        comment=s.rfind("\n// Offline UI catalog;",0,start)
        s=s[:comment if comment>=0 else start].rstrip()+"\n"
    else:
        s=replace_once(s,'private func L(_ vi: String, _ en: String) -> String { vietnamese ? vi : en }','''private func L(_ vi: String, _ en: String) -> String {
    if vietnamese { return vi }
    return ExtraUILanguage.text(en, ExtraUILanguage.normalize(captureMode ? captureArg("--language") : UserDefaults.standard.string(forKey: languageKey)))
}''',"macOS translation route")
        s,n=re.subn(r'Text\("(?:English|Tiếng Việt)"\)\.tag\("(?:en|vi)"\);\s*Text\("(?:English|Tiếng Việt)"\)\.tag\("(?:en|vi)"\)','ForEach(ExtraUILanguage.choices.map { $0.0 }, id: '+chr(92)+chr(92)+'.self) { code in Text(ExtraUILanguage.name(code)).tag(code) }',s,count=1)
        if n!=1: raise ValueError("Missing macOS language picker")
        s=s.replace('Picker("Language", selection: $language)','Picker(L("Ngôn ngữ","Language"), selection: $language)')
        s=s.replace('Locale(identifier: vietnamese ? "vi_VN" : "en_US")','Locale(identifier: ExtraUILanguage.normalize(captureArg("--language")))')
        s=s.replace('Locale(identifier: language == "vi" ? "vi_VN" : "en_US")','Locale(identifier: ExtraUILanguage.normalize(language))')
    assert "ForEach(ExtraUILanguage.choices" in s
    return s.rstrip()+"\n\n"+swift.replace("import Foundation\n","").strip()+"\n"

def update(w):
    changed=[]
    def read(p): return (w/p).read_text()
    def put(p,s):
        file=w/p
        if file.exists() and file.read_text()==s:return False
        file.parent.mkdir(parents=True,exist_ok=True);file.write_text(s)
        changed.append(str(p));return True
    if (w/mac).is_file():
        dirty=put(mac,patch_mac(read(mac)))
        if (w/plist).is_file():
            s=read(plist)
            if "<string>zh-Hans</string>" not in s:
                s=replace_once(s,"<string>vi</string>","<string>vi</string>\n\t\t<string>fr</string>\n\t\t<string>es</string>\n\t\t<string>de</string>\n\t\t<string>ja</string>\n\t\t<string>zh-Hans</string>","macOS localizations")
                dirty=True
            if dirty:
                s=bump_number(s,r'(<key>CFBundleShortVersionString</key>\s*<string>\d+\.\d+\.)(\d+)')
                s=bump_number(s,r'(<key>CFBundleVersion</key>\s*<string>)(\d+)')
            put(plist,s)
    if (w/a/"MainActivity.kt").is_file():
        dirty=put(a/"MainActivity.kt",patch_android(read(a/"MainActivity.kt")))
        p=a/"UiLanguage.kt"
        dirty=put(p,patch_kt(read(p)) if (w/p).is_file() else base_android) or dirty
        dirty=put(a/"ExtraUiLanguage.kt",kt) or dirty
        if not (w/test).is_file(): put(test,base_test)
        else:
            old=read(test)
            old=old.replace('listOf("vi","en")','listOf("en","vi","fr","es","de","ja","zh-Hans")')
            put(test,old)
        if dirty and (w/ab).is_file():
            s=bump_number(read(ab),r'(versionCode = )(\d+)')
            s,n=re.subn(r'(versionName = "[^"\n]*?)(\d+)(")',lambda m:m[1]+str(int(m[2])+1)+m[3],s,count=1)
            if n!=1: raise ValueError("Android version format")
            put(ab,s)
    if (w/i/"BoomApp.swift").is_file():
        dirty=put(i/"BoomApp.swift",patch_ios(read(i/"BoomApp.swift")))
        p=i/"AppLanguage.swift"
        dirty=put(p,patch_app_language(read(p)) if (w/p).is_file() else base_ios) or dirty
        dirty=put(i/"ExtraUILanguage.swift",swift) or dirty
        if dirty and (w/ib).is_file():
            s=bump_number(read(ib),r'(CURRENT_PROJECT_VERSION: ")(\d+)')
            s,n=re.subn(r'(MARKETING_VERSION: "[^"\n]*?)(\d+)(")',lambda m:m[1]+str(int(m[2])+1)+m[3],s,count=1)
            if n!=1: raise ValueError("iOS version format")
            put(ib,s)
    if not any((w/p).is_file() for p in [mac,a/"MainActivity.kt",i/"BoomApp.swift"]):
        return []
    put(catalog,rows)
    return changed

def main():
    git(root,"fetch","--prune","origin","+refs/heads/*:refs/remotes/origin/*")
    git(root,"config","user.name","github-actions[bot]")
    git(root,"config","user.email","41898282+github-actions[bot]@users.noreply.github.com")
    branches=git(root,"for-each-ref","--format=%(refname:strip=3)","refs/remotes/origin",capture=True).splitlines()
    report=[]
    for branch in branches:
        if branch=="HEAD":continue
        item={"branch":branch}
        with tempfile.TemporaryDirectory(prefix="ue-localization-") as folder:
            work=pathlib.Path(folder)/"worktree"
            try:
                git(root,"worktree","add","--detach",str(work),"refs/remotes/origin/"+branch)
                before=git(work,"rev-parse","HEAD",capture=True).strip()
                changed=update(work)
                if changed:
                    git(work,"add","--",*changed)
                    git(work,"diff","--cached","--check")
                    git(work,"commit","-m","Sync seven offline UI languages; preserve branch-specific speaker code")
                    git(work,"push","origin","HEAD:refs/heads/"+branch)
                after=git(work,"rev-parse","HEAD",capture=True).strip()
                remote=git(root,"ls-remote","origin","refs/heads/"+branch,capture=True).split()
                if not remote or remote[0]!=after:raise ValueError("Remote HEAD differs")
                item.update(status="updated" if changed else "already synchronized",before=before,sha=after,files=changed)
            except Exception as e:
                item.update(status="blocked",error=str(e))
            finally:
                if work.exists():subprocess.run(["git","-C",str(root),"worktree","remove","--force",str(work)],check=False)
        print(json.dumps(item,ensure_ascii=False),flush=True);report.append(item)
    out=root/"localization-sync-report.json"
    out.write_text(json.dumps(report,ensure_ascii=False,indent=2))
    if any(x["status"]=="blocked" for x in report):sys.exit(1)

if __name__=="__main__":main()
