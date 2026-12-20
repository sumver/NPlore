/*
 * Twig's browser page: tree + icon grid + toolbar + upload queue + viewers.
 *
 * Plain ES5 on purpose (see page.css). Every request goes to the same origin
 * and the page never trusts a path from the URL beyond what the server resolves.
 */
(function () {
  'use strict';

  var CFG = window.TWIG_CFG || {};
  var L = window.TWIG_L || {};
  var CSRF = CFG.csrfHeader || 'X-Twig-Csrf';
  var READ_ONLY = !!CFG.readOnly;

  var S = {
    path: '/',
    parent: null,
    entries: [],
    rootLabel: CFG.label || '/',
    writable: true,
    focus: null,
    marked: {},
    marker: false,
    hidden: false,
    expanded: {},
    treeKids: {},
    uploads: [],
    busy: false,
    viewer: null,
    text: null,
    drag: null,
    slideTimer: null
  };

  /** Nesting depth of dragenter/dragleave so the drop overlay does not flicker. */
  var dragDepth = 0;

  // ---------- paths ----------

  function norm(p) {
    p = String(p || '/').replace(/\\/g, '/');
    if (p.charAt(0) !== '/') p = '/' + p;
    p = p.replace(/\/+/g, '/');
    if (p.length > 1 && p.charAt(p.length - 1) === '/') p = p.slice(0, -1);
    return p;
  }
  function parts(p) {
    var a = norm(p).split('/'), out = [], i;
    for (i = 0; i < a.length; i++) if (a[i]) out.push(a[i]);
    return out;
  }
  function urlPath(p) {
    p = norm(p);
    if (p === '/') return '/';
    return p.split('/').map(encodeURIComponent).join('/');
  }
  function dirUrl(p) {
    var u = urlPath(p);
    return u === '/' ? '/' : u + '/';
  }
  function joinPath(dir, name) {
    return norm(dir) === '/' ? '/' + name : norm(dir) + '/' + name;
  }
  function parentOf(p) {
    p = norm(p);
    if (p === '/') return null;
    var i = p.lastIndexOf('/');
    return i <= 0 ? '/' : p.slice(0, i);
  }
  function fileUrl(dir, name) {
    return dirUrl(dir) + encodeURIComponent(name);
  }
  function thumbUrl(entry) {
    return dirUrl(S.path) + '?op=thumb&name=' + encodeURIComponent(entry.name) +
      '&v=' + (entry.size || 0) + '-' + (entry.mtime || 0);
  }

  // ---------- small helpers ----------

  function $(id) { return document.getElementById(id); }
  function esc(s) {
    return String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
  }
  function icon(id, cls) {
    return '<svg class="' + (cls || 'ci') + '"><use href="#' + id + '"/></svg>';
  }
  function fmtSize(n) {
    if (n < 0) return '';
    if (n < 1024) return n + ' B';
    var u = ['KB', 'MB', 'GB', 'TB'], i = -1;
    do { n /= 1024; i++; } while (n >= 1024 && i < u.length - 1);
    return (n < 10 ? n.toFixed(1) : Math.round(n)) + ' ' + u[i];
  }
  function pad2(n) { return n < 10 ? '0' + n : '' + n; }
  function fmtTime(ms) {
    if (!ms) return '';
    var d = new Date(ms);
    return d.getFullYear() + '-' + pad2(d.getMonth() + 1) + '-' + pad2(d.getDate()) +
      ' ' + pad2(d.getHours()) + ':' + pad2(d.getMinutes());
  }
  function toast(msg, bad) {
    var t = $('toast');
    t.textContent = msg;
    t.className = 'on' + (bad ? ' bad' : '');
    clearTimeout(toast.timer);
    toast.timer = setTimeout(function () { t.className = ''; }, 3000);
  }
  function setInfo(msg, bad) {
    var i = $('info');
    i.textContent = msg || '';
    i.className = bad ? 'err' : '';
  }

  var IMAGE = { jpg: 1, jpeg: 1, png: 1, gif: 1, webp: 1, bmp: 1, avif: 1, svg: 1, ico: 1 };
  var VIDEO = { mp4: 1, webm: 1, m4v: 1, ogv: 1, mov: 1 };
  var AUDIO = { mp3: 1, m4a: 1, aac: 1, ogg: 1, opus: 1, wav: 1, flac: 1 };
  var ARCHIVE = { zip: 1, '7z': 1, rar: 1, tar: 1, gz: 1, bz2: 1, xz: 1, zst: 1, jar: 1, tgz: 1 };
  var APP = { apk: 1, xapk: 1, apks: 1, aab: 1 };
  var DOC = { pdf: 1, doc: 1, docx: 1, xls: 1, xlsx: 1, ppt: 1, pptx: 1, rtf: 1, epub: 1 };
  var CODE = {
    kt: 1, kts: 1, java: 1, js: 1, ts: 1, json: 1, xml: 1, html: 1, htm: 1, css: 1, py: 1,
    sh: 1, bash: 1, c: 1, cpp: 1, h: 1, hpp: 1, go: 1, rs: 1, rb: 1, php: 1, yml: 1,
    yaml: 1, toml: 1, ini: 1, conf: 1, sql: 1, gradle: 1, properties: 1
  };
  var TEXT = {
    txt: 1, md: 1, log: 1, csv: 1, tsv: 1, srt: 1, ass: 1, vtt: 1, m3u: 1, m3u8: 1,
    bat: 1, cmd: 1, diff: 1, patch: 1, gitignore: 1, env: 1
  };

  function extOf(name) {
    var i = name.lastIndexOf('.');
    return i < 0 ? '' : name.slice(i + 1).toLowerCase();
  }
  function kindOf(name) {
    var e = extOf(name);
    if (IMAGE[e]) return 'image';
    if (VIDEO[e]) return 'video';
    if (AUDIO[e]) return 'audio';
    if (ARCHIVE[e]) return 'archive';
    if (APP[e]) return 'app';
    if (DOC[e] || TEXT[e]) return 'doc';
    if (CODE[e]) return 'code';
    return 'file';
  }
  function isText(name) {
    var e = extOf(name);
    return !!(TEXT[e] || CODE[e] || DOC[e] && e !== 'pdf' && e !== 'doc' && e !== 'docx' &&
      e !== 'xls' && e !== 'xlsx' && e !== 'ppt' && e !== 'pptx' && e !== 'epub');
  }
  function iconOf(entry) {
    if (entry.dir) return 'i-folder';
    return 'i-' + kindOf(entry.name);
  }

  // ---------- HTTP ----------

  function list(path, cb) {
    var x = new XMLHttpRequest();
    x.open('GET', dirUrl(path) + '?op=list&t=' + (+new Date()), true);
    x.onload = function () {
      var data = null;
      try { data = JSON.parse(x.responseText); } catch (e) { data = null; }
      if (x.status === 200 && data) { cb(null, data); return; }
      cb((data && data.error) || x.responseText || ('HTTP ' + x.status));
    };
    x.onerror = function () { cb(L.net || 'Network error'); };
    x.send();
  }

  function getJson(url, cb) {
    var x = new XMLHttpRequest();
    x.open('GET', url, true);
    x.onload = function () {
      var data = null;
      try { data = JSON.parse(x.responseText); } catch (e) { cb(L.net || 'Network error'); return; }
      if (x.status !== 200 || !data || data.ok === false) { cb((data && data.error) || ('HTTP ' + x.status)); return; }
      cb(null, data);
    };
    x.onerror = function () { cb(L.net || 'Network error'); };
    x.send();
  }

  function post(op, fields, cb) {
    var fd = new FormData(), k, v, i;
    for (k in fields) {
      if (!Object.prototype.hasOwnProperty.call(fields, k)) continue;
      v = fields[k];
      if (Object.prototype.toString.call(v) === '[object Array]') {
        for (i = 0; i < v.length; i++) fd.append(k, v[i]);
      } else fd.append(k, v);
    }
    var x = new XMLHttpRequest();
    x.open('POST', dirUrl(S.path) + '?op=' + op, true);
    x.setRequestHeader(CSRF, '1');
    x.onload = function () {
      if (x.status < 300) { if (cb) cb(null, x.responseText); }
      else if (cb) cb(x.responseText || ('HTTP ' + x.status));
      else toast(x.responseText || ('HTTP ' + x.status), true);
    };
    x.onerror = function () { if (cb) cb(L.net || 'Network error'); else toast(L.net, true); };
    x.send(fd);
  }

  // ---------- listing / rendering ----------

  function load() {
    var p = S.path;
    list(p, function (err, data) {
      if (p !== S.path) return;
      if (err) {
        S.entries = [];
        S.parent = parentOf(p);
        renderGrid();
        setInfo(err, true);
        return;
      }
      S.entries = data.entries || [];
      S.parent = data.parent === undefined ? parentOf(p) : data.parent;
      S.writable = data.writable !== false;
      if (data.root) S.rootLabel = data.root;
      pruneMarks();
      S.focus = null;
      renderGrid();
      syncTree();
      setInfo(p);
    });
  }

  function pruneMarks() {
    var keep = {}, i, e;
    for (i = 0; i < S.entries.length; i++) {
      e = S.entries[i];
      if (S.marked[e.name]) keep[e.name] = true;
    }
    S.marked = keep;
  }

  function visibleEntries() {
    var out = [], i, e;
    for (i = 0; i < S.entries.length; i++) {
      e = S.entries[i];
      if (!S.hidden && e.name.charAt(0) === '.') continue;
      out.push(e);
    }
    out.sort(function (a, b) {
      if (!!a.dir !== !!b.dir) return a.dir ? -1 : 1;
      var x = a.name.toLowerCase(), y = b.name.toLowerCase();
      return x < y ? -1 : x > y ? 1 : 0;
    });
    return out;
  }

  function markedNames() {
    var out = [], k;
    for (k in S.marked) if (S.marked[k]) out.push(k);
    out.sort();
    return out;
  }

  function renderGrid() {
    var list = visibleEntries(), html = [], i, e, marked, selected;
    for (i = 0; i < list.length; i++) {
      e = list[i];
      marked = !!S.marked[e.name];
      selected = marked || (!S.marker && S.focus === e.name);
      var disp = e.label || e.name;
      var kind = kindOf(e.name);
      var pic = !e.dir && (kind === 'image' || kind === 'video' || kind === 'app')
        ? '<div class="cimg">' + icon(iconOf(e)) +
          '<img class="thumb" loading="lazy" alt="" src="' + thumbUrl(e) +
          '" onerror="this.style.display=\'none\'"></div>'
        : icon(iconOf(e));
      html.push('<div class="cell ' + (e.dir ? 'dir' : kind) +
        (selected ? ' sel' : '') + (marked ? ' checked' : '') +
        '" data-name="' + esc(e.name) + '" data-dir="' + (e.dir ? '1' : '0') + '" draggable="true">' +
        '<input type="checkbox" class="ck"' + (marked ? ' checked' : '') + ' tabindex="-1">' +
        pic +
        '<div class="cn">' + esc(disp) + '</div>' +
        '<div class="cm">' + esc(e.dir ? '' : fmtSize(e.size)) + '</div>' +
        '</div>');
    }
    $('grid').innerHTML = html.join('');
    $('empty').className = list.length ? 'hidden' : '';

    var dirs = 0, files = 0, hidden = 0;
    for (i = 0; i < S.entries.length; i++) {
      e = S.entries[i];
      if (!e.dir && !S.hidden && e.name.charAt(0) === '.') hidden++;
      if (e.dir) dirs++; else files++;
    }
    $('cDirs').textContent = dirs;
    $('cFiles').textContent = files;
    $('cHidden').textContent = hidden ? '(' + hidden + ')' : '';
    $('cMark').textContent = markedNames().length;
    $('markedBox').className = markedNames().length ? '' : 'hidden';

    $('bUp').disabled = S.parent == null;
    var canWrite = !READ_ONLY && S.writable;
    $('bDel').disabled = !canWrite || (!markedNames().length && !S.focus);
    $('bNew').disabled = !canWrite;
    $('bRen').disabled = !canWrite || !renameTarget();
    $('bUpload').className = 'tb' + (canWrite ? '' : ' hidden');
    $('bZip').disabled = !S.entries.length;
    $('bHidden').className = 'tb' + (S.hidden ? ' on' : '');
    $('bMark').className = 'tb' + (S.marker ? ' on' : '');
    document.body.className = S.marker ? 'marker' : '';
  }

  // ---------- tree ----------

  function roots() {
    return (CFG.roots && CFG.roots.length) ? CFG.roots : [{ path: '/', label: CFG.label || '/' }];
  }

  function treeRow(path, label, depth, expanded, hasKids) {
    return '<div class="trow' + (norm(path) === norm(S.path) ? ' active' : '') +
      '" data-path="' + esc(path) + '" data-dir="1" style="padding-left:' + (depth * 14 + 2) + 'px">' +
      '<span class="texp' + (hasKids ? (expanded ? ' open' : '') : ' none') + '">\u25B6</span>' +
      icon('i-folder', 'ticon') + '<span class="tname">' + esc(label) + '</span></div>';
  }

  function renderTree() {
    var out = [], rs = roots(), i;
    for (i = 0; i < rs.length; i++) {
      out.push(treeRow(rs[i].path, rs[i].label, 0, !!S.expanded[rs[i].path], true));
      appendTree(out, rs[i].path, 1);
    }
    $('tree').innerHTML = out.join('');
    var on = document.querySelector('.trow.active');
    if (on && on.scrollIntoView) on.scrollIntoView({ block: 'nearest' });
  }

  function appendTree(out, path, depth) {
    if (!S.expanded[path]) return;
    var kids = S.treeKids[path];
    if (kids == null) {
      out.push('<div class="trow" style="padding-left:' + (depth * 14 + 2) + 'px">' +
        '<span class="texp none">\u25B6</span><span class="tname">' + esc(L.loading || '…') + '</span></div>');
      fetchKids(path);
      return;
    }
    var i, e, p;
    for (i = 0; i < kids.length; i++) {
      e = kids[i];
      if (!e.dir) continue;
      if (!S.hidden && e.name.charAt(0) === '.') continue;
      p = joinPath(path, e.name);
      out.push(treeRow(p, e.label || e.name, depth, !!S.expanded[p], true));
      appendTree(out, p, depth + 1);
    }
  }

  function fetchKids(path) {
    if (S.treeKids[path] != null) return;
    list(path, function (err, data) {
      if (err) {
        S.treeKids[path] = [];
        renderTree();
        return;
      }
      S.treeKids[path] = data.entries || [];
      renderTree();
    });
  }

  function syncTree() {
    var rs = roots(), chain = null, i;
    for (i = 0; i < rs.length; i++) {
      var root = norm(rs[i].path);
      var here = norm(S.path);
      if (here === root || here.indexOf(root === '/' ? '/' : root + '/') === 0) {
        var rel = root === '/' ? here.replace(/^\/+/, '') : here.slice(root.length).replace(/^\/+/, '');
        var ps = rel ? rel.split('/').filter(function (x) { return x; }) : [];
        chain = [root];
        var cur = root;
        for (var j = 0; j < ps.length; j++) {
          cur = cur === '/' ? '/' + ps[j] : cur + '/' + ps[j];
          chain.push(cur);
        }
        break;
      }
    }
    if (!chain) { renderTree(); return; }
    function step(i) {
      if (i >= chain.length) { renderTree(); return; }
      var p = chain[i];
      S.expanded[p] = true;
      if (S.treeKids[p] == null) {
        list(p, function (err, data) {
          if (err) { renderTree(); return; }
          S.treeKids[p] = data.entries || [];
          step(i + 1);
        });
      } else step(i + 1);
    }
    step(0);
  }

  // ---------- navigation ----------

  function go(path) {
    path = norm(path);
    if (path === norm(S.path)) { load(); return; }
    S.path = path;
    S.marked = {};
    S.focus = null;
    try { history.pushState(null, '', dirUrl(path)); } catch (e) { /* file:// etc. */ }
    if ($('treePane').className === 'open') $('treePane').className = '';
    load();
  }

  function bindEvents() {
    window.addEventListener('popstate', function () {
      S.path = norm(decodeURIComponent(location.pathname));
      S.marked = {};
      load();
    });

    $('tree').addEventListener('click', function (ev) {
      var row = ev.target;
      while (row && row !== this && !row.getAttribute('data-path')) row = row.parentNode;
      if (!row || row === this) return;
      var p = row.getAttribute('data-path');
      var cls = (ev.target.getAttribute && ev.target.getAttribute('class')) || '';
      if (cls.indexOf('texp') >= 0) {
        S.expanded[p] = !S.expanded[p];
        if (S.expanded[p] && S.treeKids[p] == null) fetchKids(p); else renderTree();
        return;
      }
      go(p);
    });

    $('grid').addEventListener('click', function (ev) {
      var cell = ev.target;
      while (cell && cell !== this && !cell.getAttribute('data-name')) cell = cell.parentNode;
      if (!cell || cell === this) return;
      var name = cell.getAttribute('data-name');
      if (ev.target.className === 'ck') {
        toggleMark(name, ev.target.checked);
        return;
      }
      if (S.marker) {
        toggleMark(name, !S.marked[name]);
        return;
      }
      S.focus = name;
      var entry = findEntry(name);
      if (!entry) return;
      if (entry.dir) go(joinPath(S.path, name)); else openFile(entry);
    });

    $('grid').addEventListener('dblclick', function (ev) {
      var cell = ev.target;
      while (cell && cell !== this && !cell.getAttribute('data-name')) cell = cell.parentNode;
      if (!cell || cell === this || S.marker) return;
      var entry = findEntry(cell.getAttribute('data-name'));
      if (entry && !entry.dir) download(entry.name);
    });

    // ---- toolbar ----
    $('bUp').onclick = function () { if (S.parent != null) go(S.parent); };
    $('bDel').onclick = function () { askDelete(); };
    $('bNew').onclick = function () { askNewFolder(); };
    $('bRen').onclick = function () { askRename(); };
    $('bZip').onclick = function () { downloadZip(); };
    $('bHidden').onclick = function () { S.hidden = !S.hidden; S.treeKids = {}; renderGrid(); renderTree(); };
    $('bMark').onclick = function () {
      S.marker = !S.marker;
      if (!S.marker) S.marked = {};
      renderGrid();
      setInfo(S.marker ? (L.selectHint || '') : S.path);
    };
    $('bRefresh').onclick = function () { S.treeKids = {}; load(); };
    $('bTree').onclick = function () { $('treePane').className = $('treePane').className === 'open' ? '' : 'open'; };
    $('menuBtn').onclick = function () { showMenu(); };
    $('uCancelAll').onclick = function () { cancelAllUploads(); };

    $('fileInput').onchange = function () {
      enqueue(this.files);
      this.value = '';
    };
    // right-click: download / delete for the entry under the pointer
    $('grid').addEventListener('contextmenu', function (ev) {
      var cell = ev.target;
      while (cell && cell !== this && !cell.getAttribute('data-name')) cell = cell.parentNode;
      if (!cell || cell === this) return;
      showContextMenu(ev, cell);
    });
    document.addEventListener('click', function (ev) {
      if (!ev.target.closest || !ev.target.closest('.ctxmenu')) closeContextMenu();
      // Non-modal dialogs: a click outside dismisses them and stops there, so the same
      // click cannot also open a file or close the viewer underneath.
      var dlg = $('dlg');
      if (dlg.className.indexOf('hidden') >= 0) return;
      if (ev.target.closest && ev.target.closest('#dlg')) return;
      closeDlg();
      ev.preventDefault();
      ev.stopPropagation();
    }, true);
    document.addEventListener('scroll', closeContextMenu, true);
    bindFileDrop();

    bindDrag();
    bindViewer();
    bindText();
    bindKeys();
  }

  function findEntry(name) {
    for (var i = 0; i < S.entries.length; i++) if (S.entries[i].name === name) return S.entries[i];
    return null;
  }

  function toggleMark(name, on) {
    if (on) S.marked[name] = true; else delete S.marked[name];
    renderGrid();
  }

  function renameTarget() {
    var names = markedNames();
    if (names.length === 1) return names[0];
    if (S.focus) return S.focus;
    return null;
  }

  function openFile(entry) {
    var kind = kindOf(entry.name);
    if (kind === 'image' || kind === 'video' || kind === 'audio') openViewer(entry.name, kind);
    else if (isText(entry.name)) openText(entry.name);
    else download(entry.name);
  }

  function download(name) {
    var a = document.createElement('a');
    a.href = fileUrl(S.path, name);
    a.download = name;
    document.body.appendChild(a);
    a.click();
    document.body.removeChild(a);
  }

  // ---------- write operations ----------

  function askNewFolder() {
    if (READ_ONLY || !S.writable) return;
    promptName(L.newFolder || 'New folder', '', function (name) {
      if (!name) return;
      post('mkdir', { name: name }, function (err) {
        if (err) { toast(err, true); return; }
        refreshSoon();
      });
    });
  }

  function askRename() {
    if (READ_ONLY || !S.writable) return;
    var name = renameTarget();
    if (!name) return;
    promptName(L.rename || 'Rename', name, function (to) {
      if (!to || to === name) return;
      post('rename', { name: name, to: to }, function (err) {
        if (err) { toast(err, true); return; }
        refreshSoon();
      });
    });
  }

  function askDelete() {
    var names = markedNames();
    if (!names.length && S.focus) names = [S.focus];
    askDeleteNames(names);
  }

  /** Confirm and delete exactly these entries (toolbar, keyboard and the context menu all end here). */
  function askDeleteNames(names) {
    if (READ_ONLY || !S.writable || !names.length) return;
    deleteNames(names, null);
  }

  /** Delete with confirmation; [after] runs after a successful delete (viewers update their own list). */
  function deleteNames(names, after) {
    confirmBox(L.del || 'Delete',
      (L.delConfirm || 'Delete?') + '\n' + names.join('\n'),
      function () {
        post('delete', { name: names }, function (err) {
          if (err) { toast(err, true); return; }
          S.marked = {};
          if (after) after();
          refreshSoon();
        });
      }, true);
  }

  // ---------- context menu ----------

  function closeContextMenu() {
    var m = document.getElementById('ctxmenu');
    if (m && m.parentNode) m.parentNode.removeChild(m);
  }

  function showContextMenu(ev, cell) {
    var name = cell.getAttribute('data-name');
    var entry = findEntry(name);
    if (!entry) return;
    var marked = markedNames();
    var names = (S.marked[name] && marked.length) ? marked : [name];
    var items = [];
    if (!entry.dir) {
      items.push({ text: L.download || 'Download', run: function () {
        for (var i = 0; i < names.length; i++) download(names[i]);
      } });
    }
    if (entry.dir || names.length > 1) {
      items.push({ text: L.zip || 'ZIP', run: function () { downloadZipNames(names); } });
    }
    if (!READ_ONLY && S.writable) {
      items.push({ text: L.del || 'Delete', run: function () { askDeleteNames(names); } });
    }
    openMenu(ev, items);
  }

  /** The menu of one file that is already open in a viewer: download / delete. */
  function fileMenuItems(name) {
    var items = [{ text: L.download || 'Download', run: function () { download(name); } }];
    if (!READ_ONLY && S.writable) {
      items.push({ text: L.del || 'Delete', run: function () {
        deleteNames([name], function () { afterDeleteOpenFile(name); });
      } });
    }
    return items;
  }

  /** Close whatever viewer shows [name] after it was deleted, or move it to the next file. */
  function afterDeleteOpenFile(name) {
    var v = S.viewer;
    if (v) {
      for (var i = 0; i < v.list.length; i++) {
        if (v.list[i].name !== name) continue;
        v.list.splice(i, 1);
        if (i < v.index) v.index--;
        else if (i === v.index && v.index >= v.list.length) v.index = v.list.length - 1;
        break;
      }
      if (!v.list.length) { closeViewer(); return; }
      if (v.index < 0) v.index = 0;
      renderViewer();
    }
    if (S.text && S.text.name === name) {
      $('textv').className = 'hidden';
      S.text = null;
    }
  }

  function openMenu(ev, items) {
    ev.preventDefault();
    closeContextMenu();
    if (!items.length) return;
    var m = document.createElement('div');
    m.id = 'ctxmenu';
    m.className = 'ctxmenu';
    for (var i = 0; i < items.length; i++) {
      (function (it) {
        var d = document.createElement('div');
        d.className = 'ctxitem';
        d.textContent = it.text;
        d.onclick = function () { closeContextMenu(); it.run(); };
        m.appendChild(d);
      })(items[i]);
    }
    document.body.appendChild(m);
    var x = Math.min(ev.clientX, window.innerWidth - m.offsetWidth - 6);
    var y = Math.min(ev.clientY, window.innerHeight - m.offsetHeight - 6);
    m.style.left = Math.max(4, x) + 'px';
    m.style.top = Math.max(4, y) + 'px';
  }

  function refreshSoon() {
    S.treeKids = {};
    load();
  }

  // ---------- drag: grid items -> a tree folder ----------

  function bindDrag() {
    $('grid').addEventListener('dragstart', function (ev) {
      var cell = ev.target;
      while (cell && cell !== this && !cell.getAttribute('data-name')) cell = cell.parentNode;
      if (!cell || cell === this) return;
      var name = cell.getAttribute('data-name');
      var names = markedNames();
      if (!names.length || names.indexOf(name) < 0) names = [name];
      S.drag = { dir: S.path, names: names };
      try {
        ev.dataTransfer.effectAllowed = 'copyMove';
        ev.dataTransfer.setData('text/plain', names.join('\n'));
      } catch (e) { /* older browsers */ }
    });
    $('grid').addEventListener('dragend', function () { S.drag = null; clearDrop(); });

    $('tree').addEventListener('dragover', function (ev) {
      var row = dropRow(ev.target);
      if (!row) return;
      ev.preventDefault();
      clearDrop();
      row.className += ' drop';
      ev.dataTransfer.dropEffect = 'copy';
    });
    $('tree').addEventListener('dragleave', function (ev) {
      var row = dropRow(ev.target);
      if (row) row.className = row.className.replace(' drop', '');
    });
    $('tree').addEventListener('drop', function (ev) {
      var row = dropRow(ev.target);
      if (!row) return;
      ev.preventDefault();
      clearDrop();
      var dst = row.getAttribute('data-path');
      var drag = S.drag;
      S.drag = null;
      if (!drag || !drag.names.length) return;
      if (norm(dst) === norm(drag.dir)) { toast(L.copied || 'Copied'); return; }
      confirmBox(L.copy || 'Copy',
        (L.copyAsk || 'Copy %1$d item(s) to %2$s?')
          .replace('%1$d', drag.names.length).replace('%2$s', dst),
        function () { transfer('copy', drag, dst); }, false,
        [{ text: L.move || 'Move', run: function () { transfer('move', drag, dst); } }]);
    });

    function dropRow(el) {
      while (el && el !== $('tree') && !el.getAttribute('data-path')) el = el.parentNode;
      return el && el !== $('tree') ? el : null;
    }
  }

  function clearDrop() {
    var rows = $('tree').getElementsByClassName('trow'), i;
    for (i = 0; i < rows.length; i++) rows[i].className = rows[i].className.replace(' drop', '');
  }

  function transfer(op, drag, dst) {
    post(op, { dst: dst, name: drag.names }, function (err) {
      if (err) { toast(err, true); return; }
      S.marked = {};
      S.treeKids = {};
      toast(op === 'move' ? (L.moved || 'Moved') : (L.copied || 'Copied'));
      load();
    });
  }

  // ---------- zip ----------

  function downloadZip() {
    var names = markedNames();
    if (!names.length) {
      var list = visibleEntries(), i;
      for (i = 0; i < list.length; i++) names.push(list[i].name);
    }
    downloadZipNames(names);
  }

  function downloadZipNames(names) {
    if (!names.length) return;
    var b64 = '';
    try {
      b64 = btoa(unescape(encodeURIComponent(names.join('\n'))));
    } catch (e) { b64 = ''; }
    var url = dirUrl(S.path) + '?op=zip' + (b64 ? '&sel=' + encodeURIComponent(b64) : '');
    var a = document.createElement('a');
    a.href = url;
    document.body.appendChild(a);
    a.click();
    document.body.removeChild(a);
  }

  // ---------- drop files from the OS ----------

  function hasFiles(dt) {
    if (!dt || !dt.types) return false;
    for (var i = 0; i < dt.types.length; i++) if (dt.types[i] === 'Files') return true;
    return false;
  }

  /** Files dropped onto a folder cell (or a tree row) upload into that folder. */
  function dropTargetOf(el) {
    while (el && el !== document.body) {
      var cls = el.getAttribute ? (el.getAttribute('class') || '') : '';
      if (cls.indexOf('cell') >= 0 && el.getAttribute('data-dir') === '1') {
        return { path: joinPath(S.path, el.getAttribute('data-name')), el: el };
      }
      if (cls.indexOf('trow') >= 0 && el.getAttribute('data-path')) {
        return { path: el.getAttribute('data-path'), el: el };
      }
      el = el.parentNode;
    }
    return { path: S.path, el: null };
  }

  function dropOverlay() {
    var d = document.getElementById('dropzone');
    if (d) return d;
    d = document.createElement('div');
    d.id = 'dropzone';
    d.innerHTML = '<b></b><small></small>';
    document.body.appendChild(d);
    return d;
  }

  function clearDropMarks() {
    var marked = document.querySelectorAll('.cell.drop, .trow.drop');
    for (var i = 0; i < marked.length; i++) marked[i].className = marked[i].className.replace(' drop', '');
  }

  function showDrop(target) {
    var d = dropOverlay();
    d.className = 'on';
    d.getElementsByTagName('b')[0].textContent = L.dropHint || 'Drop files to upload';
    d.getElementsByTagName('small')[0].textContent = target;
    clearDropMarks();
  }

  function hideDrop() {
    var d = document.getElementById('dropzone');
    if (d) d.className = '';
    clearDropMarks();
    dragDepth = 0;
  }

  /** Overlays that cover the page (viewers) do not accept uploads. */
  function viewerCovering() {
    return !!S.viewer || $('textv').className !== 'hidden';
  }

  function bindFileDrop() {
    window.addEventListener('dragenter', function (ev) {
      if (!hasFiles(ev.dataTransfer) || S.drag || viewerCovering()) return;
      dragDepth++;
      var t = dropTargetOf(ev.target);
      showDrop(t.path);
      if (t.el) t.el.className += ' drop';
    });
    window.addEventListener('dragover', function (ev) {
      if (!hasFiles(ev.dataTransfer) || S.drag || viewerCovering()) return;
      ev.preventDefault();
      ev.dataTransfer.dropEffect = 'copy';
      var t = dropTargetOf(ev.target);
      showDrop(t.path);
      if (t.el) t.el.className += ' drop';
    });
    window.addEventListener('dragleave', function (ev) {
      if (!hasFiles(ev.dataTransfer) || S.drag) return;
      if (!ev.relatedTarget) { hideDrop(); return; } // left the window (or the drag was cancelled)
      dragDepth = Math.max(0, dragDepth - 1);
      if (dragDepth === 0) hideDrop();
    });
    window.addEventListener('dragend', function () { hideDrop(); });
    window.addEventListener('drop', function (ev) {
      if (!hasFiles(ev.dataTransfer) || S.drag || viewerCovering()) return;
      ev.preventDefault();
      var t = dropTargetOf(ev.target);
      var items = dropItems(ev.dataTransfer);
      hideDrop();
      collectDrop(items, t.path, function (collected) { enqueueItems(collected); });
    });
  }

  /** Files and folders from a drop: entries keep their folder structure for the walk below. */
  function dropItems(dt) {
    var out = [], i, it, en, f;
    if (dt.items && dt.items.length) {
      for (i = 0; i < dt.items.length; i++) {
        it = dt.items[i];
        if (it.kind !== 'file') continue;
        en = it.webkitGetAsEntry ? it.webkitGetAsEntry() : null;
        if (en) { out.push({ entry: en }); continue; }
        f = it.getAsFile ? it.getAsFile() : null;
        if (f) out.push({ file: f });
      }
    }
    if (!out.length && dt.files) {
      for (i = 0; i < dt.files.length; i++) out.push({ file: dt.files[i] });
    }
    return out;
  }

  /**
   * Walk dropped files/folders into per-file queue entries; directories are created on the
   * server with `merge-folder` (same name = existing folder, a file with that name is an error).
   */
  function collectDrop(items, target, done) {
    if (READ_ONLY || !S.writable) { toast(L.readonly || 'Read-only', true); return; }
    var dir = norm(target || S.path), out = [], i = 0;
    if (!items || !items.length) return;

    function mergeFolder(baseDir, name, cb) {
      var x = new XMLHttpRequest();
      x.open('POST', dirUrl(baseDir) + '?op=merge-folder&name=' + encodeURIComponent(name), true);
      x.setRequestHeader(CSRF, '1');
      x.onload = function () {
        if (x.status < 300) cb(null);
        else cb(x.responseText || ('HTTP ' + x.status));
      };
      x.onerror = function () { cb(L.net || 'Network error'); };
      x.send();
    }

    function walk(entry, baseDir, prefix, next) {
      if (entry.isFile) {
        entry.file(function (file) {
          out.push({ file: file, name: prefix + entry.name, dir: baseDir });
          next();
        }, function () { next(); });
        return;
      }
      if (!entry.isDirectory) { next(); return; }
      mergeFolder(baseDir, entry.name, function (err) {
        if (err) { toast(err, true); next(); return; }
        var childDir = joinPath(baseDir, entry.name);
        var reader = entry.createReader();
        function readMore() {
          reader.readEntries(function (children) {
            if (!children.length) { next(); return; }
            var j = 0;
            (function nextChild() {
              if (j >= children.length) { readMore(); return; }
              walk(children[j++], childDir, prefix + entry.name + '/', nextChild);
            })();
          }, function () { next(); });
        }
        readMore();
      });
    }

    function step() {
      if (i >= items.length) { done(out); return; }
      var item = items[i++];
      if (item.entry) walk(item.entry, dir, '', step);
      else if (item.file) { out.push({ file: item.file, name: item.file.name, dir: dir }); step(); }
      else step();
    }
    step();
  }

  // ---------- uploads ----------

  function enqueue(files, target) {
    if (READ_ONLY || !S.writable) { toast(L.readonly || 'Read-only', true); return; }
    if (!files || !files.length) return;
    var dir = norm(target || S.path), items = [], i;
    for (i = 0; i < files.length; i++) items.push({ file: files[i], name: files[i].name, dir: dir });
    enqueueItems(items);
  }

  function hasActiveUpload() {
    for (var i = 0; i < S.uploads.length; i++) {
      if (S.uploads[i].state === 'wait' || S.uploads[i].state === 'run') return true;
    }
    return false;
  }

  function enqueueItems(items) {
    if (!items || !items.length) return;
    if (!hasActiveUpload()) remainingConflictAction = null;
    for (var i = 0; i < items.length; i++) {
      var it = items[i];
      S.uploads.push({
        file: it.file, name: it.name || it.file.name, state: 'wait', dir: norm(it.dir || S.path),
        loaded: 0, total: it.file.size || 0, speed: 0, last: 0, t0: 0
      });
    }
    renderUploads();
    pump();
  }

  function pump() {
    if (S.busy) return;
    var u = null, i;
    for (i = 0; i < S.uploads.length; i++) {
      if (S.uploads[i].state === 'wait') { u = S.uploads[i]; break; }
    }
    if (!u) {
      var any = false, failed = 0;
      for (i = 0; i < S.uploads.length; i++) {
        if (S.uploads[i].state === 'done') any = true;
        if (S.uploads[i].state === 'bad') failed++;
      }
      remainingConflictAction = null;
      if (any) { S.treeKids = {}; load(); }
      if (failed) toast(L.uploadFailed || 'Upload failed', true);
      setTimeout(function () { S.uploads = []; renderUploads(); }, 1200);
      return;
    }
    startUpload(u);
  }

  function uploadStopped(u, msg) {
    if (u.state !== 'run') return;
    u.state = 'bad';
    if (msg) toast(msg, true);
    S.busy = false;
    renderUploads();
    pump();
  }

  function uploadDone(u) {
    u.state = 'done';
    u.loaded = u.total;
    S.busy = false;
    renderUploads();
    pump();
  }

  /** Cancel the running upload and everything still waiting behind it (conflict dialog closed). */
  function cancelPendingUploads() {
    var i, it, x;
    for (i = 0; i < S.uploads.length; i++) {
      it = S.uploads[i];
      if (it.state === 'wait' || it.state === 'run') it.state = 'bad';
    }
    for (i = 0; i < S.uploads.length; i++) {
      it = S.uploads[i];
      x = it.xhr;
      it.xhr = null;
      if (x) { try { x.abort(); } catch (e) { /* already finished */ } }
    }
    S.busy = false;
    renderUploads();
    pump();
  }

  // Name conflicts: check first, then ask skip / auto-numbered rename / overwrite; the
  // "apply to all" box remembers the answer until this upload batch ends.
  var remainingConflictAction = null;

  function ensureConflictDialog() {
    var d = $('upload-conflict');
    if (d || !document.createElement) return d;
    d = document.createElement('dialog');
    d.id = 'upload-conflict';
    d.innerHTML = '<form method="dialog">' +
      '<div class="conflict-heading"><h2 id="conflict-title">' +
      esc(L.conflictTitle || 'A file with the same name exists') + '</h2>' +
      '<button class="conflict-close" value="" aria-label="' + esc(L.close || 'Close') + '">' +
      icon('i-x') + '</button></div>' +
      '<p id="conflict-name"></p>' +
      '<label><input type="checkbox" id="conflict-all">' +
      esc(L.applyAll || 'Apply to all that follow') + '</label>' +
      '<div class="conflict-actions">' +
      '<button value="skip" autofocus>' + esc(L.skip || 'Skip') + '</button>' +
      '<button value="rename">' + esc(L.renameAuto || 'Rename (auto-numbered)') + '</button>' +
      '<button value="overwrite" class="primary">' + esc(L.overwrite || 'Overwrite') + '</button>' +
      '</div></form>';
    document.body.appendChild(d);
    return d;
  }

  function conflictAction(relName, cb) {
    if (remainingConflictAction) { cb(remainingConflictAction); return; }
    var d = ensureConflictDialog();
    if (!d || !d.showModal) {
      var ok = window.confirm((L.conflictTitle || 'A file with the same name exists') + '\n' + relName +
        '\n' + (L.overwrite || 'Overwrite') + '?');
      cb(ok ? 'overwrite' : 'skip');
      return;
    }
    $('conflict-name').textContent = relName;
    $('conflict-all').checked = false;
    d.returnValue = '';
    function onClose() {
      d.removeEventListener('close', onClose);
      var v = d.returnValue || '';
      if (v && $('conflict-all').checked) remainingConflictAction = v;
      cb(v || null);
    }
    d.addEventListener('close', onClose);
    d.showModal();
  }

  function startUpload(u) {
    u.state = 'run';
    u.t0 = +new Date();
    u.last = u.t0;
    u.lastLoaded = 0;
    u.loaded = 0;
    S.busy = true;
    renderUploads();
    var dir = u.dir || S.path;

    function request(op, body, extra, onload) {
      var x = new XMLHttpRequest();
      u.xhr = x;
      x.open('POST', dirUrl(dir) + '?op=' + op + '&name=' + encodeURIComponent(u.file.name) + (extra || ''), true);
      x.setRequestHeader(CSRF, '1');
      if (body) {
        x.upload.onprogress = function (ev) {
          if (!ev.lengthComputable) return;
          var now = +new Date();
          u.loaded = ev.loaded;
          u.total = ev.total;
          if (now - u.last > 250) {
            u.speed = (ev.loaded - (u.lastLoaded || 0)) / ((now - u.last) / 1000);
            u.lastLoaded = ev.loaded;
            u.last = now;
          }
          renderUploads();
          var fill = document.getElementById('uf' + S.uploads.indexOf(u));
          if (fill) fill.style.width = (u.total ? (u.loaded / u.total * 100) : 0) + '%';
        };
      }
      x.onload = function () {
        if (u.xhr === x) u.xhr = null;
        onload(x);
      };
      x.onerror = function () {
        if (u.xhr === x) u.xhr = null;
        uploadStopped(u, L.net || 'Network error');
      };
      x.onabort = function () {
        if (u.xhr === x) u.xhr = null;
        uploadStopped(u, null);
      };
      x.send(body || null);
    }

    function send(extra) {
      request('upload-file', u.file, extra, function (x) {
        if (x.status === 412) {
          conflictAction(u.name, function (action) {
            if (!action) { cancelPendingUploads(); return; }
            if (action === 'skip') { uploadDone(u); return; }
            send(action === 'rename' ? '&rename=1' : '&overwrite=1');
          });
          return;
        }
        if (x.status >= 300) { uploadStopped(u, (x.responseText || '') + ' (' + x.status + ')'); return; }
        uploadDone(u);
      });
    }

    request('upload-file', null, '&check=1', function (x) {
      if (x.status === 204) { send(''); return; }
      if (x.status === 412) {
        conflictAction(u.name, function (action) {
          if (!action) { cancelPendingUploads(); return; }
          if (action === 'skip') { uploadDone(u); return; }
          send(action === 'rename' ? '&rename=1' : '&overwrite=1');
        });
        return;
      }
      if (x.status >= 300) { uploadStopped(u, (x.responseText || '') + ' (' + x.status + ')'); return; }
      send('');
    });
  }

  function renderUploads() {
    var box = $('uploadBox');
    if (!S.uploads.length) { box.className = 'hidden'; return; }
    box.className = '';
    var done = 0, i;
    for (i = 0; i < S.uploads.length; i++) if (S.uploads[i].state !== 'wait') done++;
    $('uTitle').textContent = (L.uploading || 'Uploading…') + ' ' +
      (S.uploads.length > 1 ? (done + '/' + S.uploads.length) : '');
    var html = [];
    for (i = 0; i < S.uploads.length; i++) {
      var u = S.uploads[i];
      var pct = u.total ? Math.min(100, u.loaded / u.total * 100) : (u.state === 'done' ? 100 : 0);
      var stat = u.state === 'done' ? (L.done || 'Done') :
        u.state === 'bad' ? (L.failed || 'Failed') :
          u.state === 'wait' ? '' :
            (u.speed > 0 ? fmtSize(Math.round(u.speed)) + '/s' : '');
      html.push('<div class="uitem ' + (u.state === 'done' ? 'done' : u.state === 'bad' ? 'bad' : '') + '">' +
        '<div class="un"><i>' + esc(u.name) + '</i>' +
        '<span>' + (u.total ? fmtSize(u.total) : '') + '</span>' +
        '<button data-cancel="' + i + '">' + esc(L.cancel || 'Cancel') + '</button></div>' +
        '<div class="up"><div class="ubar"><div class="ufill" id="uf' + i + '" style="width:' + pct + '%"></div></div>' +
        '<span class="ustat">' + esc(stat) + '</span></div></div>');
    }
    $('uList').innerHTML = html.join('');
    var cs = $('uList').getElementsByTagName('button'), j;
    for (j = 0; j < cs.length; j++) {
      cs[j].onclick = function () {
        var idx = +this.getAttribute('data-cancel');
        var u = S.uploads[idx];
        if (!u) return;
        if (u.xhr) u.xhr.abort(); else u.state = 'bad';
        renderUploads();
        pump();
      };
    }
  }

  function cancelAllUploads() {
    for (var i = 0; i < S.uploads.length; i++) {
      if (S.uploads[i].xhr) S.uploads[i].xhr.abort(); else S.uploads[i].state = 'bad';
    }
    renderUploads();
    pump();
  }
  // ---------- dialogs ----------

  function closeDlg() {
    $('cover').className = 'hidden';
    $('dlg').className = 'dlg hidden';
  }

  function askBox(opts) {
    // Non-modal on purpose: no dimming cover, and a click anywhere outside dismisses the
    // box (that click is swallowed so it does not also act on the page). Deleting a file
    // while looking at it should not lock the whole page until answered.
    $('dlg').className = 'dlg';
    $('dlgTitle').textContent = opts.title || '';
    $('dlgMsg').textContent = opts.msg || '';
    var inp = $('dlgInput');
    if (opts.value == null) { inp.className = 'hidden'; inp.value = ''; }
    else { inp.className = ''; inp.value = opts.value; }
    var box = $('dlgButtons');
    box.innerHTML = '';
    var buttons = (opts.buttons || []).slice();
    buttons.push({ text: L.cancel || 'Cancel', run: function () { } });
    for (var i = 0; i < buttons.length; i++) {
      (function (b) {
        var el = document.createElement('button');
        el.textContent = b.text;
        if (b.cls) el.className = b.cls;
        el.onclick = function () {
          var v = inp.value;
          closeDlg();
          if (b.run && !b.keep) b.run(v);
        };
        box.appendChild(el);
      })(buttons[i]);
    }
    if (opts.value != null) {
      setTimeout(function () { inp.focus(); inp.select(); }, 30);
      inp.onkeydown = function (ev) {
        if (ev.keyCode === 13) { ev.preventDefault(); box.getElementsByTagName('button')[0].click(); }
        else if (ev.keyCode === 27) { ev.preventDefault(); closeDlg(); }
      };
    }
    var first = box.getElementsByTagName('button');
    if (first.length) first[0].focus();
  }

  function promptName(title, value, cb) {
    askBox({
      title: title, value: value,
      buttons: [{ text: L.ok || 'OK', cls: 'pri', run: function (v) { cb((v || '').trim()); } }]
    });
  }

  function confirmBox(title, msg, onOk, danger, extra) {
    var buttons = [{ text: L.ok || 'OK', cls: danger ? 'danger' : 'pri', run: onOk }];
    if (extra) buttons = buttons.concat(extra);
    askBox({ title: title, msg: msg, buttons: buttons });
  }

  function showMenu() {
    askBox({
      title: L.help || 'Help',
      msg: L.helpBody || '',
      buttons: [
        { text: L.reload || 'Reload', run: function () { location.reload(); } }
      ]
    });
  }

  // ---------- media viewer ----------

  function mediaSiblings(name, kind) {
    var list = [], i, e;
    for (i = 0; i < S.entries.length; i++) {
      e = S.entries[i];
      if (e.dir || kindOf(e.name) !== kind) continue;
      if (!S.hidden && e.name.charAt(0) === '.') continue;
      list.push(e);
    }
    list.sort(function (a, b) { return a.name.toLowerCase() < b.name.toLowerCase() ? -1 : 1; });
    return list;
  }

  function openViewer(name, kind) {
    var list = mediaSiblings(name, kind), idx = -1, i;
    for (i = 0; i < list.length; i++) if (list[i].name === name) idx = i;
    if (idx < 0) return;
    stopSlide();
    S.viewer = { kind: kind, list: list, index: idx, dir: S.path };
    $('viewer').className = '';
    renderViewer();
  }

  function closeViewer() {
    stopSlide();
    var body = $('vBody');
    body.innerHTML = '';
    $('viewer').className = 'hidden';
    S.viewer = null;
  }

  function stopSlide() {
    if (S.slideTimer) { clearInterval(S.slideTimer); S.slideTimer = null; }
    $('vSlide').className = 'tb';
  }

  function renderViewer() {
    var v = S.viewer;
    if (!v) return;
    var e = v.list[v.index];
    if (!e) { closeViewer(); return; }
    $('vName').textContent = e.name;
    $('vCounter').textContent = (v.index + 1) + ' / ' + v.list.length;
    $('vInfo').textContent = fmtSize(e.size) + '  ' + fmtTime(e.mtime);
    $('vPrev').disabled = v.list.length < 2;
    $('vNext').disabled = v.list.length < 2;
    $('vSlide').className = 'tb' + (v.kind !== 'image' ? ' hidden' : S.slideTimer ? ' on' : '');
    var vWrite = !READ_ONLY && S.writable;
    $('vDel').className = 'tb' + (vWrite ? '' : ' hidden');
    $('vRen').className = 'tb' + (vWrite ? '' : ' hidden');
    var body = $('vBody');
    body.innerHTML = '';
    var el;
    if (v.kind === 'image') {
      el = document.createElement('img');
      el.alt = e.name;
      el.onload = function () { $('vInfo').textContent = el.naturalWidth + '×' + el.naturalHeight; };
    } else if (v.kind === 'video') {
      el = document.createElement('video');
      el.controls = true;
      el.autoplay = true;
      el.onloadedmetadata = function () {
        if (isFinite(el.duration)) $('vInfo').textContent = fmtDuration(el.duration);
      };
    } else {
      el = document.createElement('audio');
      el.controls = true;
      el.autoplay = true;
    }
    el.src = fileUrl(v.dir, e.name);
    body.appendChild(el);
  }

  function fmtDuration(sec) {
    var m = Math.floor(sec / 60), s = Math.floor(sec % 60);
    return m + ':' + pad2(s);
  }

  function viewerStep(delta) {
    var v = S.viewer;
    if (!v || v.list.length < 2) return;
    v.index = (v.index + delta + v.list.length) % v.list.length;
    renderViewer();
  }

  function toggleSlide() {
    var v = S.viewer;
    if (!v || v.kind !== 'image') return;
    if (S.slideTimer) { stopSlide(); return; }
    $('vSlide').className = 'tb on';
    S.slideTimer = setInterval(function () { viewerStep(1); }, 4000);
  }

  function viewerDelete() {
    if (READ_ONLY || !S.writable) return;
    var v = S.viewer;
    if (!v) return;
    var e = v.list[v.index];
    if (!e) return;
    confirmBox(L.del || 'Delete', (L.delConfirm || 'Delete?') + '\n' + e.name, function () {
      post('delete', { name: [e.name] }, function (err) {
        if (err) { toast(err, true); return; }
        v.list.splice(v.index, 1);
        if (!v.list.length) { closeViewer(); refreshSoon(); return; }
        if (v.index >= v.list.length) v.index = v.list.length - 1;
        renderViewer();
        refreshSoon();
      });
    }, true);
  }

  function viewerRename() {
    if (READ_ONLY || !S.writable) return;
    var v = S.viewer;
    if (!v) return;
    var e = v.list[v.index];
    if (!e) return;
    promptName(L.rename || 'Rename', e.name, function (to) {
      if (!to || to === e.name) return;
      post('rename', { name: e.name, to: to }, function (err) {
        if (err) { toast(err, true); return; }
        e.name = to;
        e.size = e.size;
        v.list[v.index] = e;
        renderViewer();
        refreshSoon();
      });
    });
  }

  function viewerFullscreen() {
    var el = $('viewer');
    if (document.fullscreenElement) { document.exitFullscreen(); return; }
    if (el.requestFullscreen) el.requestFullscreen();
  }

  function bindViewer() {
    $('vPrev').onclick = function () { viewerStep(-1); };
    $('vNext').onclick = function () { viewerStep(1); };
    $('vSlide').onclick = toggleSlide;
    $('vClose').onclick = closeViewer;
    $('vFs').onclick = viewerFullscreen;
    $('vDel').onclick = function () { if (!READ_ONLY) viewerDelete(); };
    $('vRen').onclick = function () { if (!READ_ONLY) viewerRename(); };
    $('vDl').onclick = function () {
      var v = S.viewer;
      if (v && v.list[v.index]) download(v.list[v.index].name);
    };
    $('viewer').addEventListener('click', function (ev) {
      if (ev.target === $('vBody')) closeViewer();
    });
    // right-click on the opened picture / video: download or delete it in place
    $('vBody').addEventListener('contextmenu', function (ev) {
      var v = S.viewer;
      if (!v || !v.list[v.index]) return;
      openMenu(ev, fileMenuItems(v.list[v.index].name));
    });
  }

  // ---------- text viewer ----------

  function openText(name) {
    if (!isText(name)) return;
    getJson(dirUrl(S.path) + '?op=read&name=' + encodeURIComponent(name), function (err, data) {
      if (err) { toast(err, true); return; }
      S.text = { name: name, charset: data.charset || 'UTF-8', truncated: !!data.truncated };
      $('tName').textContent = name + (data.truncated ? ' (' + (L.truncated || '…') + ')' : '');
      var area = $('tArea');
      area.value = data.text || '';
      area.readOnly = true;
      area.className = 'wrap';
      $('tWrap').className = 'tb on';
      $('tEdit').className = 'tb' + (READ_ONLY || !S.writable ? ' hidden' : '');
      $('tSave').className = 'tb hidden';
      $('textv').className = '';
      area.scrollTop = 0;
    });
  }

  function bindText() {
    $('tClose').onclick = function () { $('textv').className = 'hidden'; S.text = null; };
    $('tWrap').onclick = function () {
      var a = $('tArea');
      a.className = a.className === 'wrap' ? '' : 'wrap';
      this.className = 'tb' + (a.className === 'wrap' ? ' on' : '');
    };
    $('tEdit').onclick = function () {
      var a = $('tArea');
      if (a.readOnly) {
        a.readOnly = false;
        $('tSave').className = 'tb on';
        $('tEdit').className = 'tb hidden';
        a.focus();
      }
    };
    $('tSave').onclick = function () {
      var t = S.text;
      if (!t || READ_ONLY || !S.writable) return;
      post('write', { name: t.name, text: $('tArea').value, charset: t.charset }, function (err) {
        if (err) { toast((L.saveFailed || 'Save failed') + ': ' + err, true); return; }
        toast(L.saved || 'Saved');
        $('tArea').readOnly = true;
        $('tSave').className = 'tb hidden';
        $('tEdit').className = 'tb';
        refreshSoon();
      });
    };
    $('tSave').className = 'tb hidden';
    // right-click in the opened text file: download or delete (while editing, keep the
    // browser's own copy/paste menu)
    $('textv').addEventListener('contextmenu', function (ev) {
      if (!S.text) return;
      var area = $('tArea');
      if (!area.readOnly && ev.target === area) return;
      openMenu(ev, fileMenuItems(S.text.name));
    });
  }

  // ---------- keyboard ----------

  function bindKeys() {
    document.addEventListener('keydown', function (ev) {
      var tag = (ev.target && ev.target.tagName) || '';
      if (tag === 'INPUT' || tag === 'TEXTAREA') return;
      if (ev.keyCode === 27) {
        if (document.getElementById('ctxmenu')) { closeContextMenu(); return; }
        if (S.viewer) { closeViewer(); return; }
        if ($('textv').className !== 'hidden') { $('textv').className = 'hidden'; S.text = null; return; }
        if ($('dlg').className !== 'dlg hidden') { closeDlg(); return; }
      }
      if (S.viewer) {
        if (ev.keyCode === 37) { viewerStep(-1); ev.preventDefault(); }
        if (ev.keyCode === 39) { viewerStep(1); ev.preventDefault(); }
        return;
      }
      if ($('textv').className !== 'hidden' || $('dlg').className !== 'dlg hidden') return;
      if (ev.keyCode === 8) { if (S.parent != null) { go(S.parent); ev.preventDefault(); } }
      if (ev.keyCode === 116) { refreshSoon(); ev.preventDefault(); }
      if (ev.keyCode === 46 && !READ_ONLY && S.writable) { askDelete(); ev.preventDefault(); }
      if (ev.keyCode === 113 && !READ_ONLY && S.writable) { askRename(); ev.preventDefault(); }
    });
  }

  // ---------- boot ----------

  function boot() {
    S.path = norm(decodeURIComponent(location.pathname));
    bindEvents();
    load();
  }

  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', boot);
  else boot();
})();
