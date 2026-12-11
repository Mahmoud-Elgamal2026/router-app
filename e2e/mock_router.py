#!/usr/bin/env python3
"""A pretend ZTE ZXHN H188A (Lua web UI) for the emulator test. Test credentials only (admin / Test-Pass-123).
The emulator reaches it at http://10.0.2.2/ . Modes (set with GET /__mode?m=...):
  late   - the login form is built by script 2.5 s after the page loads (like the real Lua UI)
  frames - the page is a frameset and the login form lives inside a frame
  plain  - the login form is in the HTML right away
"""
import http.server, json, secrets, sys, time, urllib.parse

USER, PASS = "admin", "Test-Pass-123"
STATE = {"mode": "late", "sessions": set(), "log": []}

def xml(objs):
    out = ["<ajax_response_xml_root><IF_ERRORSTR>SUCC</IF_ERRORSTR><IF_ERRORPARAM>SUCC</IF_ERRORPARAM><IF_ERRORTYPE>SUCC</IF_ERRORTYPE>"]
    for name, insts in objs.items():
        out.append(f"<{name}>")
        for inst in insts:
            out.append("<Instance>" + "".join(f"<ParaName>{k}</ParaName><ParaValue>{v}</ParaValue>" for k, v in inst.items()) + "</Instance>")
        out.append(f"</{name}>")
    out.append("</ajax_response_xml_root>")
    return "".join(out)

DATA = {
    "devmgr_statusmgr_lua.lua": {"OBJ_DEVINFO_ID": [{"_InstID": "DEV.1", "ModelName": "ZXHN H188A", "SoftwareVer": "V6.0.10P3N12", "HardwareVer": "V1.0"}]},
    "accessdev_ssiddev_lua.lua": {
        "OBJ_WLANAP_ID": [{"_InstID": "DEV.WIFI.AP1", "ESSID": "Test_Home"}, {"_InstID": "DEV.WIFI.AP5", "ESSID": "Test_Home_5G"}],
        "OBJ_ACCESSDEV_ID": [
            {"_InstID": "1", "MACAddress": "a4:c3:f0:11:22:33", "IPAddress": "192.168.1.5", "HostName": "Redmi-Note", "AliasName": "SSID1", "WLANAPInst": "DEV.WIFI.AP1", "Active": "1"},
            {"_InstID": "2", "MACAddress": "3c:28:6d:44:55:66", "IPAddress": "192.168.1.6", "HostName": "--", "AliasName": "SSID5", "WLANAPInst": "DEV.WIFI.AP5", "Active": "1"},
            {"_InstID": "3", "MACAddress": "f4:f5:d8:77:88:99", "IPAddress": "192.168.1.7", "HostName": "Living-TV", "AliasName": "SSID1", "WLANAPInst": "DEV.WIFI.AP1", "Active": "0"}]},
    "accessdev_landevs_lua.lua": {"OBJ_ACCESSDEV_ID": [{"_InstID": "4", "MACAddress": "00:1a:2b:3c:4d:5e", "IPAddress": "192.168.1.20", "HostName": "Access-Point", "Active": "1"}]},
    "wlan_wlansssidconf_lua.lua": {
        "OBJ_WLANAP_ID": [
            {"_InstID": "DEV.WIFI.AP1", "ESSID": "Test_Home", "WLANViewName": "2.4G", "Enable": "1", "ESSIDHideEnable": "0", "BeaconType": "WPAand11i"},
            {"_InstID": "DEV.WIFI.AP2", "ESSID": "Test_Guest", "WLANViewName": "2.4G", "Enable": "0", "ESSIDHideEnable": "0", "BeaconType": "11i"},
            {"_InstID": "DEV.WIFI.AP5", "ESSID": "Test_Home_5G", "WLANViewName": "5G", "Enable": "1", "ESSIDHideEnable": "0", "BeaconType": "11i"}],
        "OBJ_WLANWPAPSK_ID": [{"_InstID": "DEV.WIFI.AP1.PSK1", "KeyPassphrase": "wifi-test-1"}, {"_InstID": "DEV.WIFI.AP2.PSK1", "KeyPassphrase": "guest-test-1"}, {"_InstID": "DEV.WIFI.AP5.PSK1", "KeyPassphrase": "wifi-test-5"}]},
    "wlan_wlanbasicadconf_lua.lua": {"OBJ_WLANSETTING_ID": [
        {"_InstID": "DEV.WIFI.RD1", "Band": "2.4GHz", "Channel": "0", "BandWidth": "Auto", "TxPower": "100"},
        {"_InstID": "DEV.WIFI.RD2", "Band": "5GHz", "Channel": "36", "BandWidth": "Auto", "TxPower": "100"}]},
    "wlan_wpsconf_lua.lua": {"OBJ_WPS_ID": [{"_InstID": "DEV.WIFI.AP1.WPS", "Enable": "1"}]},
    "app_upnp_lua.lua": {"OBJ_UPNP_ID": [{"_InstID": "IGD.UPNP", "Enable": "1"}]},
    "devmgr_remotemgr_lua.lua": {"OBJ_REMOTEMGR_ID": [{"_InstID": "IGD.RM", "HTTPRemoteEnable": "0"}]},
    "internet_wanstatus_lua.lua": {"OBJ_WAN_ID": [{"_InstID": "WAN1", "IPAddress": "41.1.2.3", "ConnStatus": "Connected", "WANCName": "PPPoE", "UpTime": "3600"}]},
}

LOGIN_FORM = '''<div class="login"><h2>ZXHN H188A</h2>
<input id="Frm_Username" name="Frm_Username" type="text" maxlength="31">
<input id="Frm_Password" name="Frm_Password" type="password" maxlength="31">
<input id="LoginId" type="button" class="loginBtn" value="Login">
<div id="errmsg" class="errorTip" style="display:none"></div></div>'''

LOGIN_JS = '''<script>
function q(u,body,cb){var x=new XMLHttpRequest();x.open(body?"POST":"GET",u,true);
 if(body)x.setRequestHeader("Content-Type","application/x-www-form-urlencoded");x.onload=function(){cb(x.responseText)};x.send(body||null);}
function build(){var a=document.getElementById("loginArea");a.innerHTML=FORM;
 document.getElementById("LoginId").onclick=function(){
  q("/?_type=loginData&_tag=login_token",null,function(tok){
   var u=document.getElementById("Frm_Username").value,p=document.getElementById("Frm_Password").value;
   q("/?_type=loginData&_tag=login_entry","action=login&Username="+encodeURIComponent(u)+"&Password="+encodeURIComponent(p)+"&_sessionTOKEN=s1",function(r){
    var j=JSON.parse(r);if(!j.loginErrMsg){(window.top||window).location.href="/";}else{var e=document.getElementById("errmsg");e.style.display="block";e.textContent=j.loginErrMsg;}
   });});};}
var FORM=%s;
q("/?_type=loginData&_tag=login_entry",null,function(){setTimeout(build,%d);});
</script>'''

def login_page(delay):
    return ("<!DOCTYPE html><html><head><title>ZXHN H188A</title><meta name='viewport' content='width=device-width'></head>"
            "<body><div id='loginArea'>Loading...</div>" + LOGIN_JS % (json.dumps(LOGIN_FORM), delay) + "</body></html>")

MAIN_PAGE = ("<!DOCTYPE html><html><head><title>ZXHN H188A</title></head><body><h1>ZXHN H188A</h1>"
             "<script>var _sessionTmpToken = \"\\x31\\x32\\x33\\x34\";</script><div id='menu'>Status | Network | Security</div></body></html>")

class H(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    def log_message(self, *a):
        pass
    def authed(self):
        c = self.headers.get("Cookie") or ""
        return any(p.strip().startswith("SID=") and p.strip()[4:] in STATE["sessions"] for p in c.split(";"))
    def send(self, body, ctype="text/html; charset=utf-8", code=200, cookie=None):
        b = body.encode()
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(b)))
        self.send_header("Cache-Control", "no-cache")
        if cookie: self.send_header("Set-Cookie", cookie)
        self.end_headers()
        self.wfile.write(b)
    def note(self, what):
        STATE["log"].append(f"{time.strftime('%H:%M:%S')} {self.command} {self.path.split('&_=')[0]} {what}")
    def do_GET(self):
        u = urllib.parse.urlparse(self.path); qs = urllib.parse.parse_qs(u.query)
        t, tag = qs.get("_type", [""])[0], qs.get("_tag", [""])[0]
        if u.path == "/__mode":
            STATE["mode"] = qs.get("m", ["late"])[0]; STATE["sessions"].clear(); self.note("mode"); return self.send("ok", "text/plain")
        if u.path == "/__log":
            return self.send("\n".join(STATE["log"]), "text/plain")
        a = self.authed(); self.note("authed" if a else "anon")
        if t == "loginData" and tag == "login_entry":
            return self.send('{"lockingTime":0,"loginErrMsg":"","promsg_retry":"","sess_token":"s1"}', "application/json")
        if t == "loginData" and tag == "login_token":
            return self.send("<ajax_response_xml_root>" + str(secrets.randbelow(10**8)) + "</ajax_response_xml_root>", "text/xml")
        if t == "menuView":
            return self.send(MAIN_PAGE if a else login_page(0))
        if t == "menuData":
            if not a: return self.send("<ajax_response_xml_root><IF_ERRORSTR>SessionTimeout</IF_ERRORSTR></ajax_response_xml_root>", "text/xml")
            return self.send(xml(DATA.get(tag, {})), "text/xml")
        if u.path == "/template.gch":
            return self.send(MAIN_PAGE if a else login_page(0))
        if u.path == "/login_frame.html":
            return self.send(login_page(2500))
        if u.path == "/top.html":
            return self.send("<html><body>ZTE</body></html>")
        if u.path in ("/", "/index.html"):
            if a: return self.send(MAIN_PAGE)
            m = STATE["mode"]
            if m == "frames":
                return self.send("<!DOCTYPE html><html><head><title>ZXHN H188A</title></head><frameset rows='40,*'>"
                                 "<frame name='top' src='/top.html'><frame name='main' src='/login_frame.html'></frameset></html>")
            return self.send(login_page(0 if m == "plain" else 2500))
        return self.send("not found", "text/plain", 404)
    def do_POST(self):
        n = int(self.headers.get("Content-Length") or 0)
        form = urllib.parse.parse_qs(self.rfile.read(n).decode(errors="replace"))
        u = urllib.parse.urlparse(self.path); qs = urllib.parse.parse_qs(u.query)
        t, tag = qs.get("_type", [""])[0], qs.get("_tag", [""])[0]
        if t == "loginData" and tag == "login_entry":
            ok = form.get("Username", [""])[0] == USER and form.get("Password", [""])[0] == PASS
            self.note("login ok" if ok else "login wrong")
            if not ok:
                return self.send('{"loginErrMsg":"The username or password is incorrect.","lockingTime":0}', "application/json")
            sid = secrets.token_hex(8); STATE["sessions"].add(sid)
            return self.send('{"loginErrMsg":"","sess_token":"s2","login_need_refresh":true}', "application/json", cookie=f"SID={sid}; path=/; HttpOnly")
        if t == "loginData" and tag == "logout_entry":
            STATE["sessions"].clear(); self.note("logout"); return self.send("{}", "application/json")
        a = self.authed(); self.note("write " + tag + (" authed" if a else " anon"))
        if not a: return self.send("<ajax_response_xml_root><IF_ERRORSTR>SessionTimeout</IF_ERRORSTR></ajax_response_xml_root>", "text/xml")
        return self.send(xml({}), "text/xml")

if __name__ == "__main__":
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 80
    http.server.ThreadingHTTPServer(("0.0.0.0", port), H).serve_forever()
