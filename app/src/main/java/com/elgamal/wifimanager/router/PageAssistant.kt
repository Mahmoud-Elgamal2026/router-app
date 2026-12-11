package com.elgamal.wifimanager.router

import org.json.JSONObject

/**
 * Fills the router's own settings page (inside the app's browser view) and presses its Apply button,
 * only after the user confirms. Works across firmware versions because it looks for fields by the
 * names routers commonly use, including inside frames.
 */
object PageAssistant {
    enum class Field(val candidates: List<String>) {
        SSID(listOf("ESSID", "SSID", "ssid", "wl_ssid", "Frm_ESSID", "SSIDName", "wlanSsid")),
        PASSWORD(listOf("KeyPassphrase", "PreSharedKey", "psk", "wpa_psk", "Frm_KeyPassphrase", "wl_wpa_psk", "WPAPSK", "key")),
        HIDDEN(listOf("ESSIDHideEnable", "HideSSID", "hidden", "wl_closed", "Frm_ESSIDHideEnable", "SSIDHide")),
        CHANNEL(listOf("Channel", "channel", "wl_channel", "Frm_Channel")),
        ENABLE(listOf("Enable", "wlEnable", "wl_radio", "Frm_Enable", "RadioEnable")),
        MAC(listOf("MACAddress", "MacAddress", "mac", "Frm_MACAddress", "SrcMac")),
        NAME(listOf("Name", "RuleName", "Frm_Name", "Description"))
    }

    private val applyWords = listOf("Apply", "Save", "OK", "Submit", "تطبيق", "حفظ", "موافق", "Btn_apply", "Btn_Apply", "Btn_DoEdit")

    /** JavaScript that returns a JSON report of which fields were found and set, and whether Apply was pressed. */
    fun fillScript(values: Map<Field, String>, pressApply: Boolean): String {
        val spec = JSONObject()
        values.forEach { (f, v) -> spec.put(f.name, JSONObject().put("names", org.json.JSONArray(f.candidates)).put("value", v)) }
        val words = org.json.JSONArray(applyWords)
        return """
(function(){
  var spec = $spec; var words = $words; var report = {found:{}, missing:[], applied:false, frames:0};
  function docs(){
    var list=[document];
    function walk(w){ for(var i=0;i<w.frames.length;i++){ try{ var d=w.frames[i].document; if(d){ list.push(d); report.frames++; walk(w.frames[i]); } }catch(e){} } }
    walk(window); return list;
  }
  function visible(el){ return !!(el.offsetWidth||el.offsetHeight||el.getClientRects().length); }
  function find(d, names){
    for(var i=0;i<names.length;i++){
      var n=names[i];
      var els=d.querySelectorAll('[name="'+n+'"],[id="'+n+'"],[name$="'+n+'"],[id$="'+n+'"]');
      for(var j=0;j<els.length;j++){ var e=els[j]; if(/INPUT|SELECT|TEXTAREA/.test(e.tagName) && visible(e)) return e; }
      for(var k=0;k<els.length;k++){ var e2=els[k]; if(/INPUT|SELECT|TEXTAREA/.test(e2.tagName)) return e2; }
    }
    return null;
  }
  function setVal(el, v){
    if(el.type==='checkbox'||el.type==='radio'){ var want=(v==='1'||v==='true'); if(el.checked!==want){ el.click(); } }
    else if(el.tagName==='SELECT'){ el.value=v; }
    else { var proto=Object.getPrototypeOf(el); var d=Object.getOwnPropertyDescriptor(proto,'value'); if(d&&d.set){d.set.call(el,v);} else {el.value=v;} }
    ['input','change','keyup','blur'].forEach(function(t){ try{ el.dispatchEvent(new Event(t,{bubbles:true})); }catch(e){} });
  }
  var all=docs(); var lastDoc=null;
  Object.keys(spec).forEach(function(key){
    var s=spec[key]; var hit=null;
    for(var i=0;i<all.length && !hit;i++){ hit=find(all[i], s.names); if(hit) lastDoc=all[i]; }
    if(hit){ setVal(hit, s.value); report.found[key]=hit.name||hit.id; } else { report.missing.push(key); }
  });
  if(${pressApply} && report.missing.length===0 && lastDoc){
    var btns=lastDoc.querySelectorAll('input[type=button],input[type=submit],button,a.btn,[class*=btn]');
    for(var b=0;b<btns.length;b++){
      var el=btns[b]; var t=((el.value||'')+' '+(el.innerText||'')+' '+(el.id||'')+' '+(el.name||'')).trim();
      for(var w=0;w<words.length;w++){ if(t.indexOf(words[w])>=0 && visible(el)){ el.click(); report.applied=true; break; } }
      if(report.applied) break;
    }
  }
  return JSON.stringify(report);
})();
""".trimIndent()
    }

    data class FillReport(val found: Map<String, String>, val missing: List<String>, val applied: Boolean)

    fun parse(result: String?): FillReport? {
        if (result == null || result == "null") return null
        return try {
            // evaluateJavascript returns a JSON string literal; unwrap it.
            val raw = if (result.startsWith("\"")) org.json.JSONTokener(result).nextValue() as String else result
            val o = JSONObject(raw)
            val found = HashMap<String, String>()
            o.optJSONObject("found")?.let { f -> f.keys().forEach { k -> found[k] = f.optString(k) } }
            val missing = ArrayList<String>()
            o.optJSONArray("missing")?.let { a -> for (i in 0 until a.length()) missing.add(a.optString(i)) }
            FillReport(found, missing, o.optBoolean("applied"))
        } catch (e: Exception) {
            null
        }
    }
}
