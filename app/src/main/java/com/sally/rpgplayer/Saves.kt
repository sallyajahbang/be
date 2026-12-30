package com.sally.rpgplayer

import android.webkit.JavascriptInterface
import java.io.File

// Reads and writes the game's own save folder, so PC saves show up
class Saves(private val dir: File) {
  private fun file(n: String) = File(dir, File(n).name)
  @JavascriptInterface fun has(n: String) = file(n).isFile
  @JavascriptInterface fun read(n: String) = runCatching { file(n).readText() }.getOrDefault("")
  @JavascriptInterface fun remove(n: String) { file(n).delete() }
  @JavascriptInterface fun write(n: String, data: String) = runCatching {
    dir.mkdirs()
    val f = file(n)
    val bak = File(dir, f.name + ".bak")
    if (f.isFile && !bak.exists()) f.copyTo(bak) // keep the original once
    f.writeText(data)
  }.isSuccess
}

const val HOOK = """<script>window.addEventListener('unhandledrejection',function(e){console.error('Promise: '+(e.reason&&e.reason.stack||e.reason))});
window.addEventListener('load',function(){if(window.SceneManager)SceneManager.isGameActive=function(){return true}});
setTimeout(function(){
var M=window.SceneManager,s=M&&M._scene,D=window.DataManager,n=s&&s.constructor.name;
if(n&&n!=='Scene_Boot')return;
function q(f){try{return f()}catch(e){return 'x'}}
console.error('Status: scene='+n+' db='+q(function(){return D.isDatabaseLoaded()})+
' global='+q(function(){return !!D.isGlobalInfoLoaded()})+' config='+q(function(){return !!ConfigManager.isLoaded()})+
' storage='+q(function(){return StorageManager.forageKeysUpdated()})+
' font='+q(function(){return FontManager.isReady()})+' gambar='+q(function(){return ImageManager.isReady()}));
},10000);</script><script>window.addEventListener('load',function(){
var S=window.StorageManager,F=window.RPGSave;if(!S||!F)return;
S.isLocalMode=function(){return true};
function put(n,d){if(!F.write(n,d))throw new Error('Gagal menulis '+n)}
if(Utils.RPGMAKER_NAME==='MZ'){
var z=function(n){return n+'.rmmzsave'};
S.saveToLocalFile=function(n,d){return new Promise(function(ok){put(z(n),d);ok()})};
S.loadFromLocalFile=function(n){return new Promise(function(ok,no){F.has(z(n))?ok(F.read(z(n))):no(new Error('Save tidak ada'))})};
S.localFileExists=function(n){return F.has(z(n))};
S.removeLocalFile=function(n){F.remove(z(n))};
}else{
var v=function(i){return i<0?'config.rpgsave':i===0?'global.rpgsave':'file'+i+'.rpgsave'};
S.saveToLocalFile=function(i,j){put(v(i),LZString.compressToBase64(j))};
S.loadFromLocalFile=function(i){return F.has(v(i))?LZString.decompressFromBase64(F.read(v(i))):null};
S.localFileExists=function(i){return F.has(v(i))};
S.removeLocalFile=function(i){F.remove(v(i))};
S.backup=S.cleanBackup=S.restoreBackup=function(){};
S.backupExists=function(){return false};
}});</script>"""
