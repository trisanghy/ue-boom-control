// Synchronize README release tables from GitHub's published release assets.
"use strict";
function syncLogic(){
  const repo="trisanghy/ue-boom-control", root="https://github.com/"+repo+"/releases";
  const channels=[
    ["androidStable",/^android-v(\d+\.\d+\.\d+)$/,false,"apk","Android 8+ · Stable","Android 8+ · Stable"],
    ["androidPreview",/^mobile-preview-android-v(\d+\.\d+\.\d+)$/,true,"apk","Android 8+ · Mobile Preview","Android 8+ · Mobile Preview"],
    ["androidLab",/^lab-android-v(\d+\.\d+\.\d+)-lab\.(\d+)$/,true,"apk","Android · LAB riêng","Android · separate LAB app"],
    ["macStable",/^macos-v(\d+\.\d+\.\d+)$/,false,"dmg","macOS 13+, Apple Silicon · Stable","macOS 13+, Apple Silicon · Stable"],
    ["macPreview",/^macos-preview-v(\d+\.\d+\.\d+)(?:-(?:build|gallery)(\d+))?$/,true,"dmg","macOS · Preview","macOS · Preview"],
    ["iosStable",/^ios-v(\d+\.\d+\.\d+)$/,false,"ipa","iOS · Kênh chính thức","iOS · Stable channel"],
    ["iosPreview",/^(?:mobile-preview-ios|ios)-v(\d+\.\d+\.\d+)$/,true,"ipa","iOS 16+ · Preview","iOS 16+ · Preview"],
    ["iosLab",/^lab-ios-v(\d+\.\d+\.\d+)$/,true,"ipa","iOS · LAB riêng","iOS · separate LAB app"]
  ];
  const validAssets=r=>Array.isArray(r.assets)?r.assets.filter(a=>a.state==="uploaded"&&a.size>0&&/^[A-Za-z0-9._-]+$/.test(a.name)&&a.browser_download_url===root+"/download/"+r.tag_name+"/"+a.name):[];
  function compare(a,b){for(let i=0;i<4;i++){const d=(b.version[i]||0)-(a.version[i]||0);if(d)return d}return (b.date||"").localeCompare(a.date||"")||a.tag.localeCompare(b.tag)}
  function select(releases){
    if(!Array.isArray(releases)||!releases.length)throw Error("Empty release API result");
    const result={};for(const [key,regex,pre,ext,vi,en] of channels){
      const candidates=[];for(const r of releases){
        if(r.draft!==false||r.prerelease!==pre||!r.published_at)continue;
        const m=regex.exec(r.tag_name);if(!m)continue;
        const assets=validAssets(r);if(!assets.some(a=>a.name==="SHA256SUMS.txt"))continue;
        let asset=assets.find(a=>ext==="apk"?a.name===`BOOM-Control-${m[1]}${key==="androidLab"?"-lab."+m[2]:""}.apk`:ext==="ipa"?(key==="iosLab"?a.name==="BOOM-Control-LAB-unsigned.ipa":a.name===`BOOM-Control-${m[1]}-unsigned.ipa`||a.name===`BOOM-Control-${m[1]}.ipa`):a.name==="UE-Boom-Control-arm64.dmg");
        if(!asset&&ext==="dmg")asset=assets.find(a=>/^UE-Boom-Control(?:-macOS-[\d.]+)?\.dmg$/.test(a.name));
        if(!asset)continue;
        candidates.push({key,vi,en,ext,tag:r.tag_name,date:r.published_at,version:[...m[1].split(".").map(Number),Number(m[2]||0)],label:key==="androidLab"?"LAB."+m[2]:m[1]+(key==="macPreview"&&m[2]&&r.tag_name.includes("-build")?" (build "+m[2]+")":""),asset,assets});
      }
      result[key]=candidates.sort(compare);
    }
    if(!Object.values(result).some(x=>x.length))throw Error("No recognized published release assets; refusing to rewrite");
    return result;
  }
  function releaseBlock(selection,en){
    const heading=en?"**Current public downloads (automatically synchronized):**":"**Bản tải công khai hiện tại (tự động đồng bộ):**";
    const lines=[heading,"",en?"| Platform / channel | Version | Direct download |":"| Nền tảng / kênh | Phiên bản | Tải trực tiếp |","|---|---|---|"];
    for(const [key,,,,vi,eng] of channels){const x=selection[key][0];if(!x){if(key!=="iosStable")lines.push(`| ${en?eng:vi} | — | ${en?"No eligible release":"Chưa có bản phù hợp"} |`);continue}
      const label=x.ext==="ipa"?(x.asset.name.includes("unsigned")?(en?"Unsigned IPA":"IPA chưa ký"):"IPA"):x.ext.toUpperCase();
      lines.push(`| ${en?eng:vi} | ${x.label} | [${label}](${x.asset.browser_download_url}) · [${en?"Release":"Chi tiết"}](${root}/tag/${x.tag}) |`);
    }
    lines.push("",en?"**Already installed on Android?** Use Settings → Check for updates. Prefer your selected channel; Stable can also offer Mobile Preview. Do not uninstall a compatible installation. LAB uses a separate package ID. An available release is not proof of physical Bluetooth testing; consult its release notes. iOS unsigned IPA requires external signing.":"**Đã cài Android?** Vào Cài đặt → Kiểm tra và tải bản cập nhật. Ưu tiên kênh đang chọn; Stable có thể chọn thêm Mobile Preview. Không gỡ bản có chữ ký tương thích. LAB có định danh riêng. Có release không đồng nghĩa đã kiểm thử Bluetooth trên loa thật; xem ghi chú từng bản. IPA chưa ký cần ký ngoài.", "",en?`[All public releases](${root}). Drafts, withdrawn releases, voice packs, archived bundles and releases without an uploaded installer and checksum manifest are excluded.`:`[Tất cả bản phát hành công khai](${root}). Không đưa vào bản nháp, bản đã thu hồi, gói giọng, gói lưu trữ hoặc release thiếu bộ cài đã tải lên và bảng mã kiểm tra.`);
    return lines.join("\n");
  }
  function galleryBlock(selection,en){
    const lines=[];
    for(const [platform,keys,files] of [["Android",["androidStable","androidPreview"],["android-01-home.png","android-04-settings.png","android-05-appearance.png"]],["iOS",["iosStable","iosPreview"],["ios-01-home.png","ios-02-settings.png","ios-03-appearance.png"]]]){
      const x=keys.flatMap(k=>selection[k]).sort(compare).find(r=>files.every(f=>r.assets.some(a=>a.name===f)));
      if(!x){lines.push(`**${platform}:** ${en?"No public screenshot set available.":"Chưa có bộ ảnh chụp công khai."}`,"");continue}
      const titles=en?["Home","Settings","Appearance"]:["Trang chính","Cài đặt","Mẫu loa"];
      lines.push(`**${platform} ${x.label}** · [${en?"Capture release":"Release chứa ảnh"}](${root}/tag/${x.tag})`,"","| "+titles.join(" | ")+" |","|---|---|---|","| "+files.map((f,i)=>`<img src="${x.assets.find(a=>a.name===f).browser_download_url}" width="240" alt="${platform} ${x.label} - ${titles[i]}">`).join(" | ")+" |","");
    }
    return lines.join("\n").trimEnd();
  }
  function replaceBlock(doc,name,value){
    const start=`<!-- UE_${name}_BEGIN -->`,end=`<!-- UE_${name}_END -->`;
    if(doc.split(start).length!==2||doc.split(end).length!==2||doc.indexOf(start)>doc.indexOf(end))throw Error("Missing or duplicate "+name+" markers");
    return doc.slice(0,doc.indexOf(start))+start+"\n"+value+"\n"+end+doc.slice(doc.indexOf(end)+end.length);
  }
  function render(doc,selection,en){return replaceBlock(replaceBlock(doc,"RELEASES",releaseBlock(selection,en)),"MOBILE_GALLERY",galleryBlock(selection,en))}
  function selftest(){
    const assert=(v,m)=>{if(!v)throw Error(m)};
    function fixture(tag,pre,name,extra=[],draft=false){return {tag_name:tag,prerelease:pre,draft,published_at:"2026-01-01T00:00:00Z",assets:[name,"SHA256SUMS.txt",...extra].filter(Boolean).map(name=>({name,state:"uploaded",size:10,browser_download_url:root+"/download/"+tag+"/"+name}))}}
    const gallery=["android-01-home.png","android-04-settings.png","android-05-appearance.png"];
    const data=[fixture("android-v0.4.99",false,"BOOM-Control-0.4.99.apk",[],true),fixture("android-v0.4.9",false,"BOOM-Control-0.4.9.apk"),fixture("android-v0.4.10",false,"BOOM-Control-0.4.10.apk"),fixture("android-v0.4.11",false,null),fixture("android-v0.4.12",true,"BOOM-Control-0.4.12.apk"),fixture("mobile-preview-android-v0.4.15",true,"BOOM-Control-0.4.15.apk"),fixture("mobile-preview-android-v0.4.14",true,"BOOM-Control-0.4.14.apk",gallery),fixture("lab-android-v0.4.35-lab.108",true,"BOOM-Control-0.4.35-lab.108.apk"),fixture("voice-vi-female-v3",true,"BOOM-Control-0.4.99.apk")];
    const s=select(data);assert(s.androidStable[0].label==="0.4.10","stable semantic sort / draft / missing installer");assert(s.androidPreview[0].label==="0.4.15","preview channel");assert(s.androidLab[0].label==="LAB.108","lab channel");assert(galleryBlock(s,false).includes("0.4.14")&&!galleryBlock(s,false).includes("0.4.15"),"gallery fallback");assert(!releaseBlock(s,true).includes("0.4.99"),"draft excluded");let missing=fixture("android-v0.5.0",false,"BOOM-Control-0.5.0.apk");missing.assets.pop();assert(select([...data,missing]).androidStable[0].label==="0.4.10","missing checksum");const doc="before\n<!-- UE_RELEASES_BEGIN -->\nold\n<!-- UE_RELEASES_END -->\n<!-- UE_MOBILE_GALLERY_BEGIN -->\nold\n<!-- UE_MOBILE_GALLERY_END -->\nafter";const updated=render(doc,s,true);assert(render(updated,s,true)===updated&&updated.endsWith("after"),"idempotent and preserves content");assert(select(data.filter(x=>x.tag_name!=="android-v0.4.10")).androidStable[0].label==="0.4.9","withdrawn fallback");assert(galleryBlock(select(data.filter(x=>!x.tag_name.endsWith("0.4.14"))),true).includes("No public screenshot set"),"withdrawn gallery removed");
  }
  return {select,render,selftest};
}
const fs=require("node:fs");
const logic=syncLogic();
logic.selftest();
if(process.argv[2]==="--self-test"){console.log("Release README policy tests passed");process.exit(0)}
const raw=JSON.parse(fs.readFileSync(process.argv[2],"utf8"));
const selection=logic.select(raw.flat());
for(const [path,en] of [["README.md",false],["README.en.md",true]]){
 const old=fs.readFileSync(path,"utf8"),next=logic.render(old,selection,en);
 if(old!==next)fs.writeFileSync(path,next);
}
