(function () {
  'use strict';

  function root() { return document.getElementById('root'); }

  // All text nodes under #root with their start offset in the joined text.
  function textNodes() {
    var walker = document.createTreeWalker(root(), NodeFilter.SHOW_TEXT, null);
    var nodes = [], pos = 0, n;
    while ((n = walker.nextNode())) {
      nodes.push({ node: n, start: pos });
      pos += n.data.length;
    }
    var text = nodes.map(function (x) { return x.node.data; }).join('');
    return { nodes: nodes, text: text };
  }

  function offsetOf(container, offset) {
    var r = document.createRange();
    r.setStart(root(), 0);
    r.setEnd(container, offset);
    return r.toString().length;
  }

  // Reads the current selection as text plus surrounding context, then clears it.
  function capture() {
    var sel = window.getSelection();
    if (!sel || sel.rangeCount === 0 || sel.isCollapsed) return null;
    var range = sel.getRangeAt(0);
    if (!root().contains(range.commonAncestorContainer)) return null;
    var s = offsetOf(range.startContainer, range.startOffset);
    var e = offsetOf(range.endContainer, range.endOffset);
    var text = textNodes().text;
    while (s < e && /\s/.test(text.charAt(s))) s++;
    while (e > s && /\s/.test(text.charAt(e - 1))) e--;
    if (e <= s) return null;
    sel.removeAllRanges();
    return {
      text: text.slice(s, e),
      prefix: text.slice(Math.max(0, s - 40), s),
      suffix: text.slice(e, e + 40),
      position: s
    };
  }

  function clearMarks() {
    var marks = document.querySelectorAll('mark.hl');
    for (var i = 0; i < marks.length; i++) {
      var m = marks[i], p = m.parentNode;
      while (m.firstChild) p.insertBefore(m.firstChild, m);
      p.removeChild(m);
    }
    root().normalize();
  }

  // Finds the best occurrence of a stored highlight, using its context to pick between repeats.
  function locate(text, h) {
    var best = -1, bestScore = -Infinity;
    var idx = text.indexOf(h.text);
    while (idx !== -1) {
      var score = 0;
      var pre = text.slice(Math.max(0, idx - h.prefix.length), idx);
      var suf = text.slice(idx + h.text.length, idx + h.text.length + h.suffix.length);
      if (h.prefix) {
        if (pre === h.prefix) score += 2;
        else if (pre.slice(-10) === h.prefix.slice(-10)) score += 1;
      }
      if (h.suffix) {
        if (suf === h.suffix) score += 2;
        else if (suf.slice(0, 10) === h.suffix.slice(0, 10)) score += 1;
      }
      score -= Math.abs(idx - h.position) / 1e7;
      if (score > bestScore) { bestScore = score; best = idx; }
      idx = text.indexOf(h.text, idx + 1);
    }
    return best;
  }

  function wrap(start, end, h) {
    var nodes = textNodes().nodes;
    for (var i = 0; i < nodes.length; i++) {
      var node = nodes[i].node, ns = nodes[i].start, ne = ns + node.data.length;
      if (ne <= start || ns >= end) continue;
      var s = Math.max(start, ns) - ns, e = Math.min(end, ne) - ns;
      if (!node.data.slice(s, e).trim()) continue;
      var mid = node;
      if (s > 0) mid = node.splitText(s);
      if (e - s < mid.data.length) mid.splitText(e - s);
      var m = document.createElement('mark');
      m.className = 'hl hl-' + (h.color || 'yellow') + (h.hasNote ? ' has-note' : '');
      m.setAttribute('data-id', String(h.id));
      mid.parentNode.insertBefore(m, mid);
      m.appendChild(mid);
    }
  }

  function applyHighlights(list) {
    clearMarks();
    var missing = [];
    for (var i = 0; i < list.length; i++) {
      var h = list[i];
      var text = textNodes().text;
      var idx = locate(text, h);
      if (idx < 0) { missing.push(h.id); continue; }
      wrap(idx, idx + h.text.length, h);
    }
    return missing;
  }

  function scrollToHighlight(id) {
    var m = document.querySelector('mark.hl[data-id="' + id + '"]');
    if (!m) return false;
    m.scrollIntoView({ block: 'center' });
    var all = document.querySelectorAll('mark.hl[data-id="' + id + '"]');
    for (var i = 0; i < all.length; i++) all[i].classList.add('flash');
    setTimeout(function () {
      for (var i = 0; i < all.length; i++) all[i].classList.remove('flash');
    }, 1500);
    return true;
  }

  function ratio() {
    var h = document.documentElement.scrollHeight - window.innerHeight;
    return h <= 0 ? 1 : Math.min(1, Math.max(0, window.scrollY / h));
  }

  function scrollToRatio(r) {
    var h = document.documentElement.scrollHeight - window.innerHeight;
    window.scrollTo(0, Math.max(0, h * r));
  }

  function setFontSize(px) {
    document.documentElement.style.setProperty('--fs', px + 'px');
  }

  var timer = null;
  window.addEventListener('scroll', function () {
    clearTimeout(timer);
    timer = setTimeout(function () { Android.progress(String(ratio())); }, 400);
  }, { passive: true });

  document.addEventListener('click', function (ev) {
    var t = ev.target;
    var m = t && t.closest ? t.closest('mark.hl') : null;
    if (m) {
      ev.preventDefault();
      ev.stopPropagation();
      Android.highlightTapped(m.getAttribute('data-id'));
    }
  }, true);

  window.Marg = {
    capture: capture,
    applyHighlights: applyHighlights,
    scrollToHighlight: scrollToHighlight,
    scrollToRatio: scrollToRatio,
    setFontSize: setFontSize
  };

  Android.ready();
  // Short articles fit on one screen: count them as read to the end.
  if (document.documentElement.scrollHeight <= window.innerHeight + 10) Android.progress('1');
})();
