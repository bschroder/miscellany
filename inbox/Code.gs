/**
 * Miscellany desktop inbox.
 *
 * A bookmarklet in desktop Chrome adds the page you're on (action=add). The Miscellany app on the phone
 * collects the waiting links (action=list), saves them to its Library, then removes them here (action=ack).
 * Links are kept in this script's own properties, in your Google account.
 *
 * Optionally, the app also sends finished articles here as Obsidian notes (POST action=note). They are saved as
 * .md files into one Drive folder: the one named in the NOTES_FOLDER script property, and no other.
 *
 * Setup: see "Desktop inbox" in the app's README. In short: paste this file into a new Apps Script project,
 * deploy it as a web app (Execute as: Me, Who has access: Anyone), then open the web app address once.
 * The first visit creates the secret key and shows the setup page.
 */

var PREFIX = 'link:';
var MAX_PENDING = 1000;
var HEADER = 'miscellany-inbox 2';
var MAX_NOTE_CHARS = 5000000;

function doGet(e) {
  var p = (e && e.parameter) || {};
  var props = PropertiesService.getScriptProperties();
  var key = props.getProperty('KEY');
  if (!key) {
    // First visit after deploying: create the key. The web app address itself is unguessable.
    var lock = LockService.getScriptLock();
    lock.waitLock(10000);
    try {
      key = props.getProperty('KEY');
      if (!key) {
        key = Utilities.getUuid().replace(/-/g, '') + Utilities.getUuid().replace(/-/g, '').slice(0, 8);
        props.setProperty('KEY', key);
      }
    } finally {
      lock.releaseLock();
    }
    return setupPage_(key);
  }
  var given = String(p.key || '').replace(/[\s"']/g, '');
  if (given !== key) {
    if (p.action === 'list' || p.action === 'ack' || p.action === 'folder') return text_(HEADER + '\nerror the key in this inbox address is wrong\n');
    var why = given
      ? 'The key in this address (' + given.length + ' characters, starting "' + esc_(given.slice(0, 4)) +
        '") doesn\'t match this inbox\'s key (' + key.length + ' characters). Check that you copied the KEY ' +
        'value from the same Apps Script project this web app belongs to.'
      : 'This address has no key in it.';
    return page_('Miscellany inbox',
      '<h1>Miscellany inbox</h1><p>' + why + '</p><p>The easiest way to get the right address: in the Apps ' +
      'Script editor, pick <b>showSetupLink</b> in the function menu next to Run, click Run, and open the link ' +
      'it prints in the Execution log.</p>');
  }
  switch (p.action) {
    case 'add': return add_(p.url, p.title);
    case 'list': return list_();
    case 'ack': return ack_(p.ids);
    case 'folder': return folderInfo_();
    default: return setupPage_(key);
  }
}

/** The app sends notes here: ?key=...&action=note&name=<file>.md, body = the note as base64 (UTF-8). */
function doPost(e) {
  var p = (e && e.parameter) || {};
  var key = PropertiesService.getScriptProperties().getProperty('KEY');
  if (!key || String(p.key || '').replace(/[\s"']/g, '') !== key) {
    return text_(HEADER + '\nerror the key in this inbox address is wrong\n');
  }
  if (p.action !== 'note') return text_(HEADER + '\nerror this inbox doesn\'t know that request\n');
  return saveNote_(p.name, e.postData ? e.postData.contents : '');
}

/** Run this from the editor after setting NOTES_FOLDER: it checks the folder and asks for Drive access. */
function checkNotesFolder() {
  var f = notesFolder_();
  Logger.log(f.folder
    ? 'Notes will be saved to "' + f.folder.getName() + '" (' + f.folder.getUrl() + ').'
    : 'Problem: ' + f.problem);
}

/** Creates or overwrites one note in the notes folder. */
function saveNote_(name, data) {
  name = String(name || '').trim();
  if (!/\.md$/i.test(name) || /[\\\/\u0000-\u001f]/.test(name) || name.charAt(0) === '.' || name.length > 200) {
    return text_(HEADER + '\nerror that isn\'t a note file name\n');
  }
  var f = notesFolder_();
  if (!f.folder) return text_(HEADER + '\nerror ' + f.problem + '\n');
  var note;
  try {
    note = Utilities.newBlob(Utilities.base64Decode(String(data || ''))).getDataAsString('UTF-8');
  } catch (err) {
    return text_(HEADER + '\nerror the note arrived damaged\n');
  }
  if (!note) return text_(HEADER + '\nerror the note arrived empty\n');
  if (note.length > MAX_NOTE_CHARS) return text_(HEADER + '\nerror the note is too long\n');
  var lock = LockService.getScriptLock();
  lock.waitLock(20000);
  try {
    var q = "title = '" + name.replace(/'/g, "\\'") + "' and trashed = false";
    var existing = f.folder.searchFiles(q);
    if (existing.hasNext()) existing.next().setContent(note);
    else f.folder.createFile(name, note, 'text/markdown');
  } finally {
    lock.releaseLock();
  }
  return text_(HEADER + '\nok saved ' + name + '\n');
}

/** For the app's "Check Drive folder" button. */
function folderInfo_() {
  var f = notesFolder_();
  return text_(HEADER + '\n' + (f.folder ? 'ok folder ' + f.folder.getName() : 'error ' + f.problem) + '\n');
}

/** The NOTES_FOLDER script property (a folder link or ID) as {folder} or {problem}. */
function notesFolder_() {
  var v = String(PropertiesService.getScriptProperties().getProperty('NOTES_FOLDER') || '').trim();
  if (!v) {
    return { problem: 'no notes folder is set up. Add the script property NOTES_FOLDER with the Drive folder\'s link' };
  }
  var m = v.match(/folders\/([-\w]+)/) || v.match(/^([-\w]{10,})$/);
  if (!m) return { problem: 'NOTES_FOLDER doesn\'t look like a Drive folder link or ID' };
  try {
    var folder = DriveApp.getFolderById(m[1]);
    if (folder.isTrashed()) return { problem: 'the NOTES_FOLDER folder is in the Drive trash' };
    return { folder: folder };
  } catch (err) {
    return { problem: 'the NOTES_FOLDER folder can\'t be opened (' + err.message + ')' };
  }
}

/** Run this from the editor to print the setup page's address (with the key) in the Execution log. */
function showSetupLink() {
  var props = PropertiesService.getScriptProperties();
  var key = props.getProperty('KEY');
  if (!key) {
    key = Utilities.getUuid().replace(/-/g, '') + Utilities.getUuid().replace(/-/g, '').slice(0, 8);
    props.setProperty('KEY', key);
  }
  var url = ScriptApp.getService().getUrl();
  if (!url) {
    Logger.log('Deploy the script as a web app first (Deploy > New deployment > Web app), then run this again.');
    return;
  }
  Logger.log('Open this in Chrome and bookmark it (keep it private):\n' + url + '?key=' + key);
}

function add_(url, title) {
  url = String(url || '').trim();
  if (!/^https?:\/\//i.test(url) || url.length > 8000) {
    return page_('Not saved', '<h1>Not saved</h1><p>Only web pages (http or https links) can be sent to Miscellany.</p>');
  }
  var lock = LockService.getScriptLock();
  lock.waitLock(10000);
  try {
    var props = PropertiesService.getScriptProperties();
    var all = props.getProperties();
    var pending = pendingKeys_(all);
    var already = pending.some(function (k) { return all[k] === url; });
    if (!already) {
      if (pending.length >= MAX_PENDING) {
        return page_('Not saved', '<h1>Inbox full</h1><p>' + MAX_PENDING + ' links are waiting. Open Miscellany on ' +
          'your phone to collect them, then try again.</p>');
      }
      props.setProperty(PREFIX + Date.now() + '-' + Math.floor(Math.random() * 1000000), url);
    }
  } finally {
    lock.releaseLock();
  }
  return page_('Saved to Miscellany',
    '<h1>Saved to Miscellany</h1><p class="item">' + esc_(title || url) + '</p>' +
    '<p>It will be in your Library the next time you open Miscellany on your phone.</p>' +
    '<script>setTimeout(function () { try { window.top.close(); } catch (e) {} }, 1800);</script>');
}

/** One line per waiting link: id, a tab, the link. Oldest first. */
function list_() {
  var all = PropertiesService.getScriptProperties().getProperties();
  var lines = [HEADER];
  pendingKeys_(all).forEach(function (k) {
    lines.push(k.slice(PREFIX.length) + '\t' + all[k]);
  });
  return text_(lines.join('\n') + '\n');
}

/** Removes links the phone has saved. ids: comma separated. */
function ack_(ids) {
  var props = PropertiesService.getScriptProperties();
  var removed = 0;
  String(ids || '').split(',').forEach(function (id) {
    id = id.trim();
    if (/^\d+-\d+$/.test(id) && props.getProperty(PREFIX + id) !== null) {
      props.deleteProperty(PREFIX + id);
      removed++;
    }
  });
  return text_(HEADER + '\nok removed ' + removed + '\n');
}

function pendingKeys_(all) {
  return Object.keys(all).filter(function (k) { return k.indexOf(PREFIX) === 0; }).sort();
}

function setupPage_(key) {
  var inbox = ScriptApp.getService().getUrl() + '?key=' + key;
  var bookmarklet = "javascript:(function(){window.open('" + inbox +
    "&action=add&url='+encodeURIComponent(location.href)+'&title='+encodeURIComponent(document.title)," +
    "'miscellany','width=460,height=260');})();";
  var waiting = pendingKeys_(PropertiesService.getScriptProperties().getProperties()).length;
  return page_('Miscellany inbox setup',
    '<h1>Miscellany inbox</h1>' +
    '<p class="note">Keep this page\'s address private: anyone who has it can add links to your inbox.</p>' +
    '<h2>1. Desktop: add the button</h2>' +
    '<p>Show the bookmarks bar (Ctrl+Shift+B), then drag this button onto it:</p>' +
    '<p><a class="btn" href="' + esc_(bookmarklet) + '">Save to Miscellany</a></p>' +
    '<p class="small">If dragging doesn\'t work: right-click the bookmarks bar, choose <b>Add page</b>, name it ' +
    '"Save to Miscellany" and paste this as the URL:</p>' +
    '<textarea readonly rows="4" onclick="this.select()">' + esc_(bookmarklet) + '</textarea>' +
    '<h2>2. Phone: connect the app</h2>' +
    '<p>Scan this code with your phone\'s camera and open the page in Chrome. Then tap Share &gt; ' +
    '<b>Save to Miscellany</b>. The app recognises this address and connects to the inbox.</p>' +
    '<div id="qr"></div>' +
    '<p class="small">Or paste the address into Miscellany under Settings &gt; Desktop inbox:</p>' +
    '<textarea readonly rows="3" onclick="this.select()">' + esc_(inbox) + '</textarea>' +
    '<h2>Waiting for the phone</h2><p>' + waiting + (waiting === 1 ? ' link' : ' links') + '</p>' +
    '<h2>Obsidian notes</h2><p>' + notesStatus_() + '</p>' +
    '<script src="https://cdnjs.cloudflare.com/ajax/libs/qrcodejs/1.0.0/qrcode.min.js"></script>' +
    '<script>try { new QRCode(document.getElementById("qr"), { text: ' + JSON.stringify(inbox) +
    ', width: 220, height: 220 }); } catch (e) { document.getElementById("qr").textContent = ' +
    '"(The code could not be drawn. Use the address below.)"; }</script>');
}

function notesStatus_() {
  if (!PropertiesService.getScriptProperties().getProperty('NOTES_FOLDER')) {
    return 'Not set up. To have the app save notes to Drive, add the script property NOTES_FOLDER (see the README).';
  }
  var f = notesFolder_();
  return f.folder ? 'Saved to the Drive folder <b>' + esc_(f.folder.getName()) + '</b>.' : 'Problem: ' + esc_(f.problem) + '.';
}

function page_(title, body) {
  var html = '<!doctype html><html><head><meta charset="utf-8"><style>' +
    'body{font:16px/1.5 system-ui,sans-serif;max-width:640px;margin:24px auto;padding:0 16px;color:#1d2b28}' +
    'h1{font-size:22px;margin:0 0 12px}h2{font-size:17px;margin:24px 0 8px}' +
    '.btn{display:inline-block;padding:8px 14px;border-radius:8px;background:#2f4a45;color:#fff;text-decoration:none}' +
    '.item{font-weight:600}.small{font-size:14px;color:#555}.note{font-size:14px;background:#f4efe0;padding:8px 10px;border-radius:6px}' +
    'textarea{width:100%;box-sizing:border-box;font:13px monospace}#qr{margin:8px 0}' +
    '</style></head><body>' + body + '</body></html>';
  return HtmlService.createHtmlOutput(html)
    .setTitle(title)
    .addMetaTag('viewport', 'width=device-width, initial-scale=1');
}

function text_(s) {
  return ContentService.createTextOutput(s).setMimeType(ContentService.MimeType.TEXT);
}

function esc_(s) {
  return String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
}
