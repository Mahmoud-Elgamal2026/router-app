// Runs the hidden router-page script from WebExec.kt against a fake router page that, like ZTE IntegCheck firmware,
// answers 400 to any change whose Check header isn't asyEncode(sha256(exact body)). Run: node tools/webexec_check.js
const crypto = require('crypto'), fs = require('fs'), vm = require('vm'), path = require('path');
const src = fs.readFileSync(path.join(__dirname, '../app/src/main/java/com/elgamal/wifimanager/ui/screens/WebExec.kt'), 'utf8');
const snippet = src.slice(src.indexOf('(function(){'), src.indexOf('})()') + 4)
  .replace('${JSONObject.quote(view)}', '"filterCriteria"').replace('${JSONObject.quote(tag)}', '"firewall_macfilterv3_lua.lua"')
  .replace('D=$data', 'D={"IF_ACTION":"Apply","_InstID":"-1","Name":"My Phone","SrcMacAddr":"AA:BB:CC:DD:EE:FF","_sessionTOKEN":""}');
const { publicKey, privateKey } = crypto.generateKeyPairSync('rsa', { modulusLength: 2048 });
function run(pageSigns) {
  const posts = [], win = { encodeURIComponent, XMLHttpRequest() { throw new Error('no xhr'); } };
  win.window = win;
  win.jQuery = { ajax(o) {
    if (o.type === 'GET') return setTimeout(() => o.complete({ status: 200, responseText: 'var _sessionTmpToken = "\\x41\\x42\\x43";' }), 1);
    posts.push(o);
    let ok = false;
    if (o.headers && o.headers.Check) ok = typeof o.data === 'string' && crypto.privateDecrypt({ key: privateKey, padding: crypto.constants.RSA_PKCS1_PADDING },
      Buffer.from(o.headers.Check, 'base64')).toString() === crypto.createHash('sha256').update(o.data, 'utf8').digest('hex');
    setTimeout(() => o.complete(ok ? { status: 200, responseText: '<IF_ERRORSTR>SUCC</IF_ERRORSTR>' } : { status: 400, responseText: '400 Bad Request' }), 1);
  } };
  if (pageSigns) {
    win.sha256 = s => crypto.createHash('sha256').update(s, 'utf8').digest('hex');
    win.asyEncode = s => crypto.publicEncrypt({ key: publicKey, padding: crypto.constants.RSA_PKCS1_PADDING }, Buffer.from(s)).toString('base64');
  }
  vm.createContext(win); vm.runInContext(snippet, win);
  return new Promise(r => setTimeout(() => r({ rw: win.__rw, posts }), 100));
}
(async () => {
  const a = await run(true);
  if (!String(a.rw).startsWith('200|[page signed]')) throw new Error('page-signed change refused: ' + a.rw);
  const want = 'IF_ACTION=Apply&_InstID=-1&Name=My%20Phone&SrcMacAddr=AA%3ABB%3ACC%3ADD%3AEE%3AFF&_sessionTOKEN=ABC';
  if (a.posts[0].data !== want) throw new Error('body differs: ' + a.posts[0].data);
  const b = await run(false);
  if (!String(b.rw).startsWith('400|[page unsigned]')) throw new Error('page without asyEncode: ' + b.rw);
  console.log('webexec_check: OK (signed by the page is accepted; body ' + want + ')');
})().catch(e => { console.error('webexec_check: FAIL', e.message); process.exit(1); });
