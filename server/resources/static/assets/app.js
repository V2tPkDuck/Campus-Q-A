/* ============================================================================
   宁事通 · 校园事务问答系统（Spring Boot 版）前端逻辑
   - 无框架、无构建，静态资源由 Spring Boot 的 classpath:/static 直接提供
   - 所有请求带 credentials: 'same-origin'，会话用 HttpOnly Cookie（Spring Security）
   - 改状态的请求先取 /api/auth/csrf，再带 X-CSRF-TOKEN 请求头
   - 统一错误处理：401 回登录页；409 提示"已被他人修改"
   ========================================================================== */
'use strict';

/* ---------------------------------------------------------------- 基础工具 */
const $ = (sel, root = document) => root.querySelector(sel);
const $$ = (sel, root = document) => Array.from(root.querySelectorAll(sel));

const state = {
  me: null,
  meta: null,
  cats: [],
  pane: 'ask',
  ticketStatus: 'all',
  ticketQuery: '',
  kb: {status: 'all', cat: 0, q: '', page: 1, size: 12, total: 0},
  review: [],
  lastAsk: null,
};

class ApiError extends Error {
  constructor(status, code, message, details) {
    super(message);
    this.status = status;
    this.code = code;
    this.details = details || {};
  }
}

/* Spring Security CSRF：登录后会话号轮换时令牌随会话保留，取一次即可复用 */
let csrfHolder = null;
async function csrfToken() {
  if (csrfHolder) return csrfHolder;
  const res = await fetch('/api/auth/csrf', {credentials: 'same-origin'});
  const data = await res.json();
  csrfHolder = (data && data.ok) ? data.data : null;
  return csrfHolder;
}

async function api(path, options = {}) {
  const opts = Object.assign({credentials: 'same-origin', headers: {}}, options);
  opts.headers = Object.assign({}, opts.headers);
  const method = String(opts.method || 'GET').toUpperCase();
  if (method !== 'GET' && method !== 'HEAD') {
    const c = await csrfToken();
    if (c) opts.headers[c.headerName] = c.token;
  }
  if (opts.body && typeof opts.body !== 'string') {
    opts.headers['Content-Type'] = 'application/json';
    opts.body = JSON.stringify(opts.body);
  }
  let res;
  try {
    res = await fetch(path, opts);
  } catch (e) {
    throw new ApiError(0, 'network', '无法连接服务，请确认 java 进程仍在运行');
  }
  if (res.status === 401 && !path.startsWith('/api/login')) {
    location.replace('/login.html');
    throw new ApiError(401, 'unauthorized', '登录已过期');
  }
  const ct = res.headers.get('Content-Type') || '';
  if (!ct.includes('application/json')) {
    if (!res.ok) throw new ApiError(res.status, 'http', '请求失败（' + res.status + '）');
    return res;
  }
  const data = await res.json();
  if (!data.ok) {
    const err = data.error || {};
    throw new ApiError(res.status, err.code || 'error', err.message || '请求失败', data.details);
  }
  return data.data;
}

function esc(s) {
  return String(s == null ? '' : s)
    .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
}

function linkify(s) {
  const safe = esc(s);
  return safe.replace(/https?:\/\/[^\s<]+/g, (raw) => {
    let url = raw, tail = '';
    while (/[）)，。；、]$/.test(url)) { tail = url.slice(-1) + tail; url = url.slice(0, -1); }
    return `<a href="${url}" target="_blank" rel="noopener noreferrer">${url}</a>${tail}`;
  });
}

function fmtTime(s, short = true) {
  if (!s) return '—';
  const t = String(s).replace('T', ' ');
  return short && t.length >= 16 ? t.slice(5, 16) : t;
}

function fmtDay(s) {
  return s ? String(s).slice(0, 10) : '—';
}

function toast(msg, isErr = false) {
  const box = $('#toast');
  box.textContent = msg;
  box.className = 'toast' + (isErr ? ' err' : '');
  box.hidden = false;
  clearTimeout(toast._t);
  toast._t = setTimeout(() => { box.hidden = true; }, 2600);
}

function loading(target, rows = 3) {
  target.innerHTML = Array.from({length: rows})
    .map(() => '<div class="skel skel-card"></div>').join('');
}

function emptyBox(text, icon = '◌') {
  return `<div class="empty"><span class="big">${icon}</span>${esc(text)}</div>`;
}

/* ---------------------------------------------------------------- 弹窗 */
function openModal(html, cls = '') {
  const mask = $('#modalMask');
  const box = $('#modalBox');
  box.className = 'modal ' + cls;
  box.innerHTML = html;
  mask.hidden = false;
  document.body.style.overflow = 'hidden';
  $$('[data-close]', box).forEach(b => b.addEventListener('click', closeModal));
  return box;
}

function closeModal() {
  $('#modalMask').hidden = true;
  document.body.style.overflow = '';
  $('#modalBox').innerHTML = '';
}

function confirmBox(title, message, okText = '确定', danger = false) {
  return new Promise(resolve => {
    const box = openModal(`
      <div class="modal-head">
        <div><h3>${esc(title)}</h3><p class="sub">${esc(message)}</p></div>
        <button class="modal-close" data-close>×</button>
      </div>
      <div class="modal-foot">
        <button class="ghost-btn" data-close>取消</button>
        <button class="primary-btn" id="cfmOk" ${danger ? 'style="background:linear-gradient(150deg,#8d3029,#a53a31)"' : ''}>${esc(okText)}</button>
      </div>`, 'narrow');
    $('#cfmOk', box).addEventListener('click', () => { closeModal(); resolve(true); });
    $$('[data-close]', box).forEach(b => b.addEventListener('click', () => resolve(false)));
  });
}

$('#modalMask').addEventListener('click', (e) => {
  if (e.target.id === 'modalMask') closeModal();
});
document.addEventListener('keydown', (e) => {
  if (e.key === 'Escape' && !$('#modalMask').hidden) closeModal();
});

/* ---------------------------------------------------------------- 会话与导航 */
const NAV = {
  ask: {label: '智能问答', icon: '◍', title: '智能问答'},
  tickets: {label: '工单', icon: '▤', title: '工单'},
  logs: {label: '我的提问', icon: '◷', title: '我的提问'},
  kb: {label: '知识库', icon: '❏', title: '知识库'},
  review: {label: '待审核', icon: '⚖', title: '待审核'},
  bookmarks: {label: '收藏', icon: '★', title: '收藏'},
  stats: {label: '运行数据', icon: '◔', title: '运行数据'},
  help: {label: '说明', icon: 'ⓘ', title: '说明'},
};

function navItems() {
  const role = state.me.role;
  if (role === 'student') {
    return [
      {group: '服务', ids: ['ask', 'tickets', 'logs', 'bookmarks']},
      {group: '关于', ids: ['help']},
    ];
  }
  if (role === 'expert') {
    return [
      {group: '服务', ids: ['ask', 'tickets', 'bookmarks']},
      {group: '治理', ids: ['kb', 'review', 'stats']},
      {group: '关于', ids: ['help']},
    ];
  }
  return [
    {group: '服务', ids: ['ask', 'tickets', 'bookmarks']},
    {group: '治理', ids: ['kb', 'stats']},
    {group: '关于', ids: ['help']},
  ];
}

function badgeFor(id) {
  const c = state.me.counts || {};
  if (id === 'kb' && state.me.role === 'expert') return c.kb_pending || 0;
  if (id === 'review') return c.kb_pending || 0;
  if (id === 'tickets') {
    return state.me.role === 'student' ? (c.my_tickets || 0) : (c.tickets_open || 0);
  }
  return 0;
}

function renderNav() {
  const nav = $('#nav');
  nav.innerHTML = navItems().map(group => {
    const items = group.ids.map(id => {
      const n = badgeFor(id);
      const label = id === 'tickets'
        ? (state.me.role === 'student' ? '我的工单' : '工单处理')
        : NAV[id].label;
      return `<button class="nav-item ${state.pane === id ? 'active' : ''}" data-pane="${id}">
        <span class="ico">${NAV[id].icon}</span>${label}${n > 0 ? `<span class="count">${n}</span>` : ''}
      </button>`;
    }).join('');
    return `<div class="nav-label">${group.group}</div>${items}`;
  }).join('');
  $$('.nav-item', nav).forEach(btn => btn.addEventListener('click', () => go(btn.dataset.pane)));
}

function renderUserbox() {
  const u = state.me;
  $('#userbox').innerHTML = `
    <span class="role-pill">${esc(u.role_label)}</span>
    <div class="avatar">${esc(u.initial)}</div>
    <div class="user-meta"><b>${esc(u.name)}</b><span>${esc(u.dept || u.username)}</span></div>
    <button class="icon-btn" id="logoutBtn" title="退出登录" style="width:auto;padding:0 9px;font-size:12px">退出</button>`;
  $('#logoutBtn').addEventListener('click', async () => {
    if (!await confirmBox('退出登录', '退出后需要重新输入账号密码。', '退出')) return;
    try { await api('/api/logout', {method: 'POST'}); } catch (e) { /* 忽略 */ }
    location.replace('/login.html');
  });
}

async function refreshMe() {
  const data = await api('/api/me');
  state.me = data.user;
  state.me.counts = data.counts || {};
  renderUserbox();
  renderNav();
}

function go(id) {
  state.pane = id;
  $$('.pane').forEach(p => { p.hidden = p.id !== 'pane-' + id; });
  $$('.nav-item').forEach(b => b.classList.toggle('active', b.dataset.pane === id));
  $('#crumbNow').textContent = NAV[id].title;
  window.scrollTo({top: 0, behavior: 'instant'});
  if (id === 'tickets') loadTickets();
  if (id === 'logs') loadLogs();
  if (id === 'kb') loadKb();
  if (id === 'review') loadReview();
  if (id === 'bookmarks') loadBookmarks();
  if (id === 'stats') loadStats();
  if (id === 'ask') loadHeroStats();
}

/* ---------------------------------------------------------------- 启动 */
async function boot() {
  try {
    const me = await api('/api/me');
    if (!me.user) { location.replace('/login.html'); return; }
    state.me = me.user;
    state.me.counts = me.counts || {};
  } catch (e) {
    location.replace('/login.html');
    return;
  }
  renderUserbox();
  renderNav();
  try {
    state.meta = await api('/api/meta');
    state.cats = state.meta.categories || [];
    $('#sideVer').textContent = 'v' + state.meta.version;
  } catch (e) {
    state.cats = [];
  }
  renderCatChips();
  bindAsk();
  bindTicket();
  bindKb();
  bindStats();
  go('ask');
  loadHot();
  loadHeroStats();
  if (state.me.role === 'student') { /* 学生默认停留在问答 */ }
}

/* ---------------------------------------------------------------- 问答 */
function renderCatChips() {
  const row = $('#catRow');
  row.innerHTML = state.cats.map(c =>
    `<button class="cat-chip" data-cat="${c.id}"><span class="dot"></span>${esc(c.name)}<span class="n">${c.count}</span></button>`
  ).join('');
  $$('.cat-chip', row).forEach(chip => {
    chip.addEventListener('click', () => {
      const on = chip.classList.contains('on');
      $$('.cat-chip', row).forEach(c => c.classList.remove('on'));
      if (!on) {
        chip.classList.add('on');
        $('#questionInput').value = '';
        $('#questionInput').placeholder = `关于「${chip.textContent.replace(/\d+$/, '').trim()}」，你想问什么？`;
        $('#questionInput').focus();
      } else {
        $('#questionInput').placeholder = '例如：转专业什么时候能申请？校园卡丢了怎么补？成绩不对怎么复核？';
      }
    });
  });
}

async function loadHot() {
  try {
    const list = await api('/api/faq/hot?limit=6');
    $('#hotList').innerHTML = `<span class="label">大家在问</span>` +
      list.map(h => `<button class="chip" data-q="${esc(h.question)}">${esc(h.question)}</button>`).join('');
    $$('#hotList .chip').forEach(b => b.addEventListener('click', () => askQuestion(b.dataset.q)));
  } catch (e) { $('#hotList').innerHTML = ''; }
}

async function loadHeroStats() {
  try {
    const s = await api('/api/ask/summary');
    const d = await api('/api/dashboard');
    $('#heroStats').innerHTML = `
      <div class="hero-stat"><b>${state.cats.length}</b><span>事务分类</span></div>
      <div class="hero-stat"><b>${d.kb.published}</b><span>已发布口径</span></div>
      <div class="hero-stat"><b>${s.hit_rate}%</b><span>我的命中率</span></div>
      <div class="hero-stat"><b>${s.tickets}</b><span>我的工单</span></div>`;
  } catch (e) { /* 忽略 */ }
}

function bindAsk() {
  const input = $('#questionInput');
  const count = $('#charCount');
  input.addEventListener('input', () => { count.textContent = `${input.value.length} / 200`; });
  input.addEventListener('keydown', (e) => {
    if ((e.ctrlKey || e.metaKey) && e.key === 'Enter') { e.preventDefault(); doAsk(); }
  });
  $('#askBtn').addEventListener('click', doAsk);
}

function askQuestion(q) {
  $('#questionInput').value = q;
  $('#charCount').textContent = `${q.length} / 200`;
  $('#questionInput').focus();
  doAsk();
}

async function doAsk() {
  const q = $('#questionInput').value.trim();
  if (q.length < 4) { toast('问题至少 4 个字，说得具体一点更容易命中', true); return; }
  const btn = $('#askBtn');
  btn.disabled = true;
  btn.textContent = '检索中…';
  try {
    const data = await api('/api/ask', {method: 'POST', body: {question: q, channel: 'qa'}});
    state.lastAsk = data;
    const card = buildAnswerCard(data, q);
    const intro = $('#askIntro');
    if (intro) intro.remove();
    const area = $('#answerArea');
    area.insertBefore(card, area.firstChild);
    while (area.children.length > 6) area.removeChild(area.lastChild);
    $('#questionInput').value = '';
    $('#charCount').textContent = '0 / 200';
    refreshMe();
    loadHot();
    if (data.hit) {
      card.scrollIntoView({behavior: 'smooth', block: 'start'});
    } else {
      card.scrollIntoView({behavior: 'smooth', block: 'start'});
    }
  } catch (e) {
    toast(e.message, true);
  } finally {
    btn.disabled = false;
    btn.textContent = '提问';
  }
}

function confidenceBar(score) {
  const n = Math.max(0, Math.min(100, Number(score) || 0));
  return `<div class="confidence">
    <div class="track"><div class="fill" style="width:${n}%"></div></div>
    <span>匹配度 ${n}%${n >= 42 ? '' : '（低于阈值 ' + (state.meta ? state.meta.threshold : '') + '）'}</span>
  </div>`;
}

function buildAnswerCard(data, question) {
  const card = document.createElement('article');
  card.className = 'answer-card';

  if (data.safety) {
    const s = data.safety;
    card.innerHTML = `
      <div class="safety-card">
        <h3>⚑ ${esc(s.title)}</h3>
        <p>${esc(s.message)}</p>
        <div class="safety-channels">
          ${(s.channels || []).map(c => `<div class="safety-channel"><b>${esc(c.name)}</b><span>${esc(c.detail)}</span></div>`).join('')}
        </div>
      </div>
      <div class="answer-actions">
        <span class="hint-line">这类问题不做自动答复，建议直接联系上面的渠道。</span>
        <span class="spacer"></span>
        <button class="ghost-btn" data-act="ticket">转人工工单</button>
      </div>`;
    $('[data-act="ticket"]', card).addEventListener('click', () => openTicketModal(question, data.ask_id, 'urgent'));
    return card;
  }

  if (!data.hit) {
    const suggestions = data.suggestions || [];
    card.innerHTML = `
      <div class="answer-head">
        <div>
          <span class="cat-badge">未命中</span>
          <h3>知识库里还没有完全对应的口径</h3>
        </div>
        <div class="answer-tools"><span class="pill warn">最高匹配度 ${data.confidence}%</span></div>
      </div>
      ${confidenceBar(data.confidence)}
      <div class="answer-text">
        <p>这不是“答不上来”就结束：你的问题已经记入未命中清单，知识库会据此补条目。现在可以先看下面相近的问题，或者直接转人工工单让事务老师答复。</p>
      </div>
      ${suggestions.length ? `<div class="steps-box"><h4>你可能想问</h4>
        ${suggestions.map(s => `<div class="suggestion"><button data-q="${esc(s.question)}">${esc(s.question)}</button><span class="score">${s.score}%</span></div>`).join('')}
      </div>` : ''}
      <div class="answer-actions">
        <button class="primary-btn" data-act="ticket">转人工工单</button>
        <button class="ghost-btn" data-act="again">换个说法再问</button>
        <span class="spacer"></span>
        <span class="hint-line">提交工单后可在这里查看处理进度</span>
      </div>`;
    $$('[data-q]', card).forEach(b => b.addEventListener('click', () => askQuestion(b.dataset.q)));
    $('[data-act="ticket"]', card).addEventListener('click', () => openTicketModal(question, data.ask_id, 'normal'));
    $('[data-act="again"]', card).addEventListener('click', () => {
      $('#questionInput').value = question;
      $('#charCount').textContent = `${question.length} / 200`;
      $('#questionInput').focus();
    });
    return card;
  }

  const item = data.item;
  const steps = item.steps || [];
  const related = data.related || [];
  card.dataset.itemId = item.id;
  card.innerHTML = `
    <div class="answer-head">
      <div>
        <span class="cat-badge">${esc(item.category_name)}</span>
        <h3>${esc(item.question)}</h3>
      </div>
      <div class="answer-tools">
        <span class="pill ok">命中 · v${item.version}</span>
        <button class="icon-btn" data-act="bookmark" title="收藏">${item.bookmarked ? '★' : '☆'}</button>
      </div>
    </div>
    ${confidenceBar(data.confidence)}
    <div class="answer-text">${String(item.answer || '').split(/\n+/).filter(Boolean).map(p => `<p>${esc(p)}</p>`).join('')}</div>
    ${steps.length ? `<div class="steps-box"><h4>办理步骤</h4>
      ${steps.map((s, i) => `<div class="step"><span class="n">${i + 1}</span><span class="t">${esc(String(s).replace(/^\d+[.、]\s*/, ''))}</span></div>`).join('')}</div>` : ''}
    <div class="meta-grid">
      <div class="meta-item"><span class="k">责任部门</span><span>${esc(item.dept || '—')}</span></div>
      <div class="meta-item"><span class="k">办理渠道</span><span>${esc(item.channel || '—')}</span></div>
      <div class="meta-item"><span class="k">更新时间</span><span>${fmtTime(item.updated_at)}</span></div>
      <div class="meta-item"><span class="k">浏览量</span><span>${item.views}</span></div>
      <div class="meta-item wide"><span class="k">政策依据</span><span>${esc(item.basis || '—')}</span></div>
      <div class="meta-item wide"><span class="k">来源说明</span><span>${linkify(item.source_note || '—')}</span></div>
    </div>
    <div class="answer-actions">
      <button class="mini-btn" data-act="useful">👍 有用</button>
      <button class="mini-btn" data-act="useless">👎 没解决</button>
      <button class="mini-btn" data-act="ticket">转人工</button>
      <button class="mini-btn" data-act="again">再问一次</button>
      <span class="spacer"></span>
      <span class="hint-line">条目 v${item.version} · ${esc(item.status_label)}</span>
    </div>
    ${related.length ? `<div class="related"><h4>同分类的其他口径</h4>
      ${related.map(r => `<button data-item="${r.id}">↗ ${esc(r.question)}</button>`).join('')}</div>` : ''}`;

  const act = (name) => $('[data-act="' + name + '"]', card);
  act('bookmark').addEventListener('click', async () => {
    try {
      const r = await api(`/api/kb/items/${item.id}/bookmark`, {method: 'POST'});
      act('bookmark').textContent = r.bookmarked ? '★' : '☆';
      toast(r.bookmarked ? '已收藏' : '已取消收藏');
    } catch (e) { toast(e.message, true); }
  });
  act('useful').addEventListener('click', () => sendFeedback(data.ask_id, true, card));
  act('useless').addEventListener('click', () => sendFeedback(data.ask_id, false, card));
  act('ticket').addEventListener('click', () => openTicketModal(question, data.ask_id, 'normal'));
  act('again').addEventListener('click', () => {
    $('#questionInput').value = question;
    $('#charCount').textContent = `${question.length} / 200`;
    $('#questionInput').focus();
  });
  $$('[data-item]', card).forEach(b => b.addEventListener('click', () => openItem(Number(b.dataset.item))));
  return card;
}

async function sendFeedback(askId, useful, card) {
  try {
    const r = await api('/api/ask/feedback', {method: 'POST', body: {ask_id: askId, useful}});
    toast(useful ? '已记录：这条口径有帮助' : '已记录：会列入改进清单');
    const hint = $('.answer-actions .hint-line', card);
    if (hint) hint.textContent = `有用 ${r.helpful} · 没用 ${r.unhelpful}`;
    $$('.mini-btn[data-act="useful"], .mini-btn[data-act="useless"]', card).forEach(b => b.disabled = true);
  } catch (e) { toast(e.message, true); }
}

/* ---------------------------------------------------------------- 转工单 */
function openTicketModal(question, askId, priority = 'normal') {
  const box = openModal(`
    <div class="modal-head">
      <div><h3>转人工工单</h3><p class="sub">事务老师会在工作时间内受理；紧急问题请直接拨打对应电话</p></div>
      <button class="modal-close" data-close>×</button>
    </div>
    <div class="field">
      <label>问题描述</label>
      <textarea id="tkQuestion" rows="4" maxlength="300">${esc(question || '')}</textarea>
      <div class="help">至少 8 个字，写清楚时间、地点、已尝试的做法，答复会更快</div>
    </div>
    <div class="field-row">
      <div class="field">
        <label>事务分类</label>
        <select id="tkCat"><option value="0">不确定 / 其他</option>
          ${state.cats.map(c => `<option value="${c.id}">${esc(c.name)}</option>`).join('')}
        </select>
      </div>
      <div class="field">
        <label>紧急程度</label>
        <select id="tkPriority">
          <option value="normal" ${priority !== 'urgent' ? 'selected' : ''}>普通</option>
          <option value="urgent" ${priority === 'urgent' ? 'selected' : ''}>紧急（影响考试/住宿/安全）</option>
        </select>
      </div>
    </div>
    <div class="modal-foot">
      <button class="ghost-btn" data-close>取消</button>
      <button class="primary-btn" id="tkSubmit">提交工单</button>
    </div>`, 'narrow');

  $('#tkSubmit', box).addEventListener('click', async () => {
    const q = $('#tkQuestion', box).value.trim();
    if (q.length < 8) { toast('请把问题描述清楚，至少 8 个字', true); return; }
    const btn = $('#tkSubmit', box);
    btn.disabled = true;
    btn.textContent = '提交中…';
    try {
      const t = await api('/api/tickets', {method: 'POST', body: {
        question: q,
        category_id: Number($('#tkCat', box).value) || 0,
        priority: $('#tkPriority', box).value,
        ask_id: askId || 0,
      }});
      closeModal();
      toast('工单已提交：' + t.code);
      refreshMe();
      if (state.pane === 'tickets') loadTickets();
      go('tickets');
    } catch (e) {
      toast(e.message, true);
      btn.disabled = false;
      btn.textContent = '提交工单';
    }
  });
}

/* ---------------------------------------------------------------- 工单 */
const TICKET_FILTERS = [
  ['all', '全部'], ['pending', '待受理'], ['accepted', '处理中'],
  ['answered', '已答复'], ['closed', '已关闭'], ['cancelled', '已取消'],
];

function bindTicket() {
  $('#ticketFilters').innerHTML = TICKET_FILTERS.map(([k, v]) =>
    `<button data-st="${k}" class="${state.ticketStatus === k ? 'on' : ''}">${v}</button>`).join('');
  $$('#ticketFilters button').forEach(b => b.addEventListener('click', () => {
    state.ticketStatus = b.dataset.st;
    $$('#ticketFilters button').forEach(x => x.classList.toggle('on', x === b));
    loadTickets();
  }));
  $('#ticketRefresh').addEventListener('click', loadTickets);
  let timer = null;
  $('#ticketSearch').addEventListener('input', (e) => {
    clearTimeout(timer);
    timer = setTimeout(() => { state.ticketQuery = e.target.value.trim(); loadTickets(); }, 260);
  });
}

function ticketTone(status) {
  return {pending: 'tone-warn', accepted: 'tone-info', answered: 'tone-ok', closed: 'tone-muted', cancelled: 'tone-muted'}[status] || 'tone-muted';
}

function ticketPill(status, label) {
  const cls = {pending: 'warn', accepted: 'info', answered: 'ok', closed: '', cancelled: ''}[status] || '';
  return `<span class="pill ${cls}">${esc(label)}</span>`;
}

async function loadTickets() {
  const list = $('#ticketList');
  loading(list, 3);
  try {
    const qs = new URLSearchParams({status: state.ticketStatus, q: state.ticketQuery, mine: state.me.role === 'student' ? '1' : '0'});
    const data = await api('/api/tickets?' + qs.toString());
    const t = data.tickets || data.counts || {};
    $('#ticketTitle').textContent = state.me.role === 'student' ? '我的工单' : '工单处理';
    $('#ticketSub').textContent = state.me.role === 'student'
      ? '从提交到答复、评价，每一步都可追溯'
      : '按状态处理学生提问；答复后可沉淀为知识草稿';

    $('#ticketFilters').innerHTML = TICKET_FILTERS.map(([k, v]) =>
      `<button data-st="${k}" class="${state.ticketStatus === k ? 'on' : ''}">${v}<span class="n">${k === 'all' ? data.total : (data.counts[k] || 0)}</span></button>`).join('');
    $$('#ticketFilters button').forEach(b => b.addEventListener('click', () => {
      state.ticketStatus = b.dataset.st;
      $$('#ticketFilters button').forEach(x => x.classList.toggle('on', x === b));
      loadTickets();
    }));

    const slow = (data.items || []).filter(x => x.slow).length;
    $('#ticketBanner').innerHTML = slow > 0
      ? `<div class="banner">⚠ 有 ${slow} 个工单等待超过 48 小时，建议优先处理。<span class="spacer"></span></div>` : '';

    if (!data.items.length) {
      list.innerHTML = emptyBox('当前筛选下没有工单', '▤');
      return;
    }
    list.innerHTML = data.items.map(tk => `
      <div class="row-card ${ticketTone(tk.status)}">
        <div class="row-thumb">${tk.priority === 'urgent' ? '⚑' : '▤'}</div>
        <div class="row-main">
          <div class="row-title">
            ${ticketPill(tk.status, tk.status_label)}
            ${tk.slow ? '<span class="pill danger">等待偏久</span>' : ''}
            <span>${esc(tk.question)}</span>
          </div>
          <div class="row-meta">
            <span>${esc(tk.code)}</span><span class="sep">·</span>
            <span>${esc(tk.user_name || '')}</span><span class="sep">·</span>
            <span>${esc(tk.category_name || '未分类')}</span><span class="sep">·</span>
            <span>${esc(tk.waiting_text)}</span>
            ${tk.assignee_name ? `<span class="sep">·</span><span>受理人 ${esc(tk.assignee_name)}</span>` : ''}
          </div>
        </div>
        <div class="row-actions">
          <button class="mini-btn" data-open="${tk.id}">查看</button>
          ${state.me.role !== 'student' && tk.status === 'pending' ? `<button class="mini-btn primary" data-accept="${tk.id}">受理</button>` : ''}
          ${state.me.role !== 'student' && tk.status === 'accepted' ? `<button class="mini-btn primary" data-answer="${tk.id}">答复</button>` : ''}
          ${state.me.role !== 'student' && tk.status === 'answered' ? `<button class="mini-btn" data-close-tk="${tk.id}">关闭</button>` : ''}
          ${state.me.role === 'student' && tk.status === 'pending' ? `<button class="mini-btn danger" data-cancel="${tk.id}">取消</button>` : ''}
        </div>
      </div>`).join('');

    $$('[data-open]', list).forEach(b => b.addEventListener('click', () => openTicket(Number(b.dataset.open))));
    $$('[data-accept]', list).forEach(b => b.addEventListener('click', () => ticketAction(Number(b.dataset.accept), 'accept')));
    $$('[data-answer]', list).forEach(b => b.addEventListener('click', () => openAnswerModal(Number(b.dataset.answer))));
    $$('[data-close-tk]', list).forEach(b => b.addEventListener('click', () => ticketAction(Number(b.dataset.closeTk), 'close')));
    $$('[data-cancel]', list).forEach(b => b.addEventListener('click', () => ticketAction(Number(b.dataset.cancel), 'cancel')));
  } catch (e) {
    list.innerHTML = emptyBox(e.message, '⚠');
  }
}

async function ticketAction(id, action) {
  const tip = {accept: ['受理工单', '受理后该工单进入处理中，其他老师不会重复受理。'],
    close: ['关闭工单', '关闭表示已办结，学生仍可看到答复内容。'],
    cancel: ['取消工单', '只有待受理的工单可以取消。']}[action];
  if (!await confirmBox(tip[0], tip[1], tip[0])) return;
  try {
    await api(`/api/tickets/${id}/${action}`, {method: 'POST'});
    toast('操作成功');
    loadTickets();
    refreshMe();
  } catch (e) { toast(e.message, true); }
}

async function openTicket(id) {
  try {
    const t = await api('/api/tickets/' + id);
    const timeline = [
      ['提交工单', t.created_at, t.user_name],
      t.assignee_name && t.status !== 'pending' ? ['受理', t.updated_at, t.assignee_name] : null,
      t.answer_at ? ['答复', t.answer_at, t.assignee_name] : null,
      t.closed_at ? ['关闭', t.closed_at, ''] : null,
    ].filter(Boolean);

    const box = openModal(`
      <div class="modal-head">
        <div>
          <div style="display:flex;gap:7px;align-items:center;flex-wrap:wrap;margin-bottom:5px">
            ${ticketPill(t.status, t.status_label)}
            <span class="pill ${t.priority === 'urgent' ? 'danger' : ''}">${esc(t.priority_label)}</span>
            ${t.slow ? '<span class="pill warn">等待偏久</span>' : ''}
          </div>
          <h3>${esc(t.question)}</h3>
          <p class="sub">${esc(t.code)} · ${esc(t.category_name || '未分类')} · ${esc(t.waiting_text)}</p>
        </div>
        <button class="modal-close" data-close>×</button>
      </div>
      ${t.answer ? `<div class="ticket-answer"><b>事务老师答复</b><p>${esc(t.answer)}</p></div>` : ''}
      <div class="kv" style="margin-top:12px">
        <span class="k">提交人</span><span>${esc(t.user_name)}</span>
        <span class="k">受理人</span><span>${esc(t.assignee_name || '尚未受理')}</span>
        <span class="k">提交时间</span><span>${fmtTime(t.created_at, false)}</span>
        <span class="k">答复时间</span><span>${t.answer_at ? fmtTime(t.answer_at, false) : '—'}</span>
        ${t.rating ? `<span class="k">满意度</span><span>${'★'.repeat(t.rating)}${'☆'.repeat(5 - t.rating)} ${esc(t.rating_comment || '')}</span>` : ''}
        ${t.kb_item_id ? `<span class="k">沉淀知识</span><span>已生成知识条目 #${t.kb_item_id}</span>` : ''}
      </div>
      <div class="tl" style="margin-top:14px">
        ${timeline.map(([what, at, who], i) => `<div class="tl-item ${i === timeline.length - 1 ? 'strong' : ''}">
          <span class="who">${esc(what)}</span><span class="when">${fmtTime(at, false)}</span>
          <span class="what">${esc(who || '')}</span></div>`).join('')}
      </div>
      <div class="modal-foot">
        ${state.me.role === 'student' && t.status === 'answered' ? `<button class="primary-btn" id="rateBtn">评价并关闭</button>` : ''}
        ${state.me.role !== 'student' && t.status === 'pending' ? `<button class="primary-btn" id="acceptBtn">受理</button>` : ''}
        ${state.me.role !== 'student' && t.status === 'accepted' ? `<button class="primary-btn" id="answerBtn">答复</button>` : ''}
        ${state.me.role !== 'student' && (t.status === 'answered' || t.status === 'closed') && !t.kb_item_id ? `<button class="ghost-btn" id="toKbBtn">沉淀为知识草稿</button>` : ''}
        <button class="ghost-btn" data-close>关闭</button>
      </div>`);

    const rateBtn = $('#rateBtn', box);
    if (rateBtn) rateBtn.addEventListener('click', () => openRateModal(t));
    const acceptBtn = $('#acceptBtn', box);
    if (acceptBtn) acceptBtn.addEventListener('click', async () => {
      try { await api(`/api/tickets/${t.id}/accept`, {method: 'POST'}); closeModal(); toast('已受理'); loadTickets(); refreshMe(); }
      catch (e) { toast(e.message, true); }
    });
    const answerBtn = $('#answerBtn', box);
    if (answerBtn) answerBtn.addEventListener('click', () => { closeModal(); openAnswerModal(t.id); });
    const toKbBtn = $('#toKbBtn', box);
    if (toKbBtn) toKbBtn.addEventListener('click', async () => {
      if (!await confirmBox('沉淀为知识草稿', '会把这条工单的答复生成知识库草稿，需补充政策依据后再提交审核。', '生成草稿')) return;
      try {
        const item = await api(`/api/tickets/${t.id}/to-kb`, {method: 'POST'});
        closeModal(); toast('已生成知识草稿 #' + item.id); loadTickets();
      } catch (e) { toast(e.message, true); }
    });
  } catch (e) { toast(e.message, true); }
}

function openAnswerModal(id) {
  const box = openModal(`
    <div class="modal-head">
      <div><h3>答复工单</h3><p class="sub">答复会直接展示给学生，请给出可执行的下一步与责任部门</p></div>
      <button class="modal-close" data-close>×</button>
    </div>
    <div class="field">
      <label>答复内容</label>
      <textarea id="ansText" rows="6" maxlength="1000" placeholder="例如：请携带学生证到行政楼 205 学籍科办理，工作日 8:30-11:30、13:30-16:30。"></textarea>
      <div class="help">至少 10 个字；涉及金额、电话请注明“以部门通知为准”</div>
    </div>
    <div class="modal-foot">
      <button class="ghost-btn" data-close>取消</button>
      <button class="primary-btn" id="ansSubmit">提交答复</button>
    </div>`, 'narrow');
  $('#ansSubmit', box).addEventListener('click', async () => {
    const a = $('#ansText', box).value.trim();
    if (a.length < 10) { toast('答复至少 10 个字', true); return; }
    try {
      await api(`/api/tickets/${id}/answer`, {method: 'POST', body: {answer: a}});
      closeModal(); toast('已答复'); loadTickets(); refreshMe();
    } catch (e) { toast(e.message, true); }
  });
}

function openRateModal(t) {
  let rating = 5;
  const box = openModal(`
    <div class="modal-head">
      <div><h3>评价这次答复</h3><p class="sub">${esc(t.code)} · 评价后工单自动关闭</p></div>
      <button class="modal-close" data-close>×</button>
    </div>
    <div class="field">
      <label>满意度</label>
      <div class="stars" id="stars">${[1, 2, 3, 4, 5].map(i => `<button class="star on" data-s="${i}">★</button>`).join('')}</div>
    </div>
    <div class="field">
      <label>补充说明（可选）</label>
      <textarea id="rateComment" rows="3" maxlength="200" placeholder="哪里还有疑问？"></textarea>
    </div>
    <div class="modal-foot">
      <button class="ghost-btn" data-close>取消</button>
      <button class="primary-btn" id="rateSubmit">提交评价</button>
    </div>`, 'narrow');

  const paint = () => $$('.star', box).forEach(s => s.classList.toggle('on', Number(s.dataset.s) <= rating));
  $$('.star', box).forEach(s => s.addEventListener('click', () => { rating = Number(s.dataset.s); paint(); }));
  $('#rateSubmit', box).addEventListener('click', async () => {
    try {
      await api(`/api/tickets/${t.id}/rate`, {method: 'POST', body: {rating, comment: $('#rateComment', box).value.trim()}});
      closeModal(); toast('感谢评价，工单已关闭'); loadTickets(); refreshMe();
    } catch (e) { toast(e.message, true); }
  });
}

/* ---------------------------------------------------------------- 我的提问 */
async function loadLogs() {
  const list = $('#logList');
  const kpis = $('#logKpis');
  loading(list, 3);
  try {
    const [s, logs] = await Promise.all([api('/api/ask/summary'), api('/api/ask/logs?limit=50')]);
    kpis.innerHTML = `
      <div class="kpi"><div class="top"><span class="k">累计提问</span><span class="ico">◷</span></div><div class="v">${s.asks}</div><div class="note">最近 50 条在下方</div></div>
      <div class="kpi"><div class="top"><span class="k">命中次数</span><span class="ico">◎</span></div><div class="v">${s.hits}</div><div class="note">命中即给出了已发布口径</div></div>
      <div class="kpi accent"><div class="top"><span class="k">命中率</span><span class="ico">%</span></div><div class="v">${s.hit_rate}<small>%</small></div><div class="note">低于阈值的提问会进入未命中清单</div></div>
      <div class="kpi"><div class="top"><span class="k">工单 / 收藏</span><span class="ico">▤</span></div><div class="v">${s.tickets}<small> / ${s.bookmarks}</small></div><div class="note">工单可追问，收藏随时回看</div></div>`;

    if (!logs.length) { list.innerHTML = emptyBox('还没有提问记录，先去问一句', '◷'); return; }
    list.innerHTML = logs.map(a => `
      <div class="row-card ${a.hit ? 'tone-ok' : (a.risk_tag ? 'tone-danger' : 'tone-warn')}">
        <div class="row-main">
          <div class="row-title">
            ${a.hit ? '<span class="pill ok">命中</span>' : (a.risk_tag ? '<span class="pill danger">高风险兜底</span>' : '<span class="pill warn">未命中</span>')}
            <span>${esc(a.question)}</span>
          </div>
          <div class="row-meta">
            <span>${fmtTime(a.created_at, false)}</span>
            ${a.hit ? `<span class="sep">·</span><span>匹配：${esc(a.matched_question || '')}</span><span class="sep">·</span><span>${a.score}%</span>` : ''}
            ${a.ticket_code ? `<span class="sep">·</span><span>工单 ${esc(a.ticket_code)}</span>` : ''}
          </div>
        </div>
        <div class="row-actions">
          ${a.matched_item_id ? `<button class="mini-btn" data-item="${a.matched_item_id}">看口径</button>` : ''}
          ${!a.hit && !a.ticket_code ? `<button class="mini-btn" data-ticket="${esc(a.question)}">转人工</button>` : ''}
          <button class="mini-btn" data-again="${esc(a.question)}">再问</button>
        </div>
      </div>`).join('');
    $$('[data-item]', list).forEach(b => b.addEventListener('click', () => openItem(Number(b.dataset.item))));
    $$('[data-again]', list).forEach(b => b.addEventListener('click', () => { go('ask'); askQuestion(b.dataset.again); }));
    $$('[data-ticket]', list).forEach(b => b.addEventListener('click', () => openTicketModal(b.dataset.ticket, 0, 'normal')));
    $('#logRefresh').onclick = loadLogs;
  } catch (e) {
    list.innerHTML = emptyBox(e.message, '⚠');
  }
}

/* ---------------------------------------------------------------- 知识条目详情 */
async function openItem(id) {
  try {
    const it = await api('/api/kb/items/' + id);
    const privileged = state.me.role !== 'student';
    const box = openModal(`
      <div class="modal-head">
        <div>
          <span class="cat-badge">${esc(it.category_name || '未分类')}</span>
          <h3 style="margin-top:6px">${esc(it.question)}</h3>
          <p class="sub">条目 #${it.id} · v${it.version} · ${esc(it.status_label)} · 更新 ${fmtTime(it.updated_at)}</p>
        </div>
        <button class="modal-close" data-close>×</button>
      </div>
      <div class="answer-text" style="margin-top:12px">${String(it.answer || '').split(/\n+/).filter(Boolean).map(p => `<p>${esc(p)}</p>`).join('')}</div>
      ${(it.steps || []).length ? `<div class="steps-box"><h4>办理步骤</h4>
        ${it.steps.map((s, i) => `<div class="step"><span class="n">${i + 1}</span><span class="t">${esc(String(s).replace(/^\d+[.、]\s*/, ''))}</span></div>`).join('')}</div>` : ''}
      <div class="meta-grid">
        <div class="meta-item"><span class="k">责任部门</span><span>${esc(it.dept || '—')}</span></div>
        <div class="meta-item"><span class="k">办理渠道</span><span>${esc(it.channel || '—')}</span></div>
        <div class="meta-item"><span class="k">浏览量</span><span>${it.views}</span></div>
        <div class="meta-item"><span class="k">有用率</span><span>${it.helpful_rate}%</span></div>
        <div class="meta-item wide"><span class="k">政策依据</span><span>${esc(it.basis || '—')}</span></div>
        <div class="meta-item wide"><span class="k">来源说明</span><span>${linkify(it.source_note || '—')}</span></div>
        ${privileged ? `<div class="meta-item"><span class="k">创建人</span><span>${esc(it.author_name || '—')}</span></div>
        <div class="meta-item"><span class="k">审核人</span><span>${esc(it.reviewer_name || '未审核')}</span></div>` : ''}
        ${it.review_note ? `<div class="meta-item wide"><span class="k">审核意见</span><span>${esc(it.review_note)}</span></div>` : ''}
      </div>
      <div class="modal-foot">
        <button class="ghost-btn" id="bmBtn">${it.bookmarked ? '★ 已收藏' : '☆ 收藏'}</button>
        ${privileged ? `<button class="ghost-btn" id="revBtn">变更记录</button>` : ''}
        ${privileged && ['draft', 'pending_review'].includes(it.status) && (it.author_name === state.me.name || state.me.role === 'expert') ? `<button class="primary-btn" id="editBtn">编辑</button>` : ''}
        <button class="ghost-btn" data-close>关闭</button>
      </div>`, 'wide');

    $('#bmBtn', box).addEventListener('click', async () => {
      try {
        const r = await api(`/api/kb/items/${it.id}/bookmark`, {method: 'POST'});
        $('#bmBtn', box).textContent = r.bookmarked ? '★ 已收藏' : '☆ 收藏';
        toast(r.bookmarked ? '已收藏' : '已取消收藏');
      } catch (e) { toast(e.message, true); }
    });
    const revBtn = $('#revBtn', box);
    if (revBtn) revBtn.addEventListener('click', async () => {
      try {
        const revs = await api(`/api/kb/items/${it.id}/revisions`);
        openModal(`
          <div class="modal-head"><div><h3>变更记录</h3><p class="sub">条目 #${it.id} 的版本历史</p></div><button class="modal-close" data-close>×</button></div>
          <div class="tl">${revs.map(r => `<div class="tl-item"><span class="who">${esc(r.editor_name || '系统')}</span>
            <span class="when">v${r.version} · ${fmtTime(r.created_at, false)}</span>
            <span class="what">${esc(r.action)} ${esc(r.note || '')}</span></div>`).join('')}</div>
          <div class="modal-foot"><button class="ghost-btn" data-close>关闭</button></div>`, 'narrow');
      } catch (e) { toast(e.message, true); }
    });
    const editBtn = $('#editBtn', box);
    if (editBtn) editBtn.addEventListener('click', () => { closeModal(); openKbEditor(it); });
  } catch (e) { toast(e.message, true); }
}

/* ---------------------------------------------------------------- 知识库列表 */
const KB_FILTERS = [['all', '全部'], ['draft', '草稿'], ['pending_review', '待审核'], ['published', '已发布'], ['archived', '已归档']];

function bindKb() {
  $('#kbCat').addEventListener('change', (e) => { state.kb.cat = Number(e.target.value); state.kb.page = 1; loadKb(); });
  let timer = null;
  $('#kbSearch').addEventListener('input', (e) => {
    clearTimeout(timer);
    timer = setTimeout(() => { state.kb.q = e.target.value.trim(); state.kb.page = 1; loadKb(); }, 260);
  });
  $('#kbNew').addEventListener('click', () => openKbEditor(null));
  $('#kbExport').addEventListener('click', () => { location.href = '/api/kb/export.csv'; });
}

function statusPill(status, label) {
  const cls = {draft: 'warn', pending_review: 'info', published: 'ok', archived: ''}[status] || '';
  return `<span class="pill ${cls}">${esc(label)}</span>`;
}

async function loadKb() {
  const list = $('#kbList');
  loading(list, 4);
  const catSel = $('#kbCat');
  if (catSel.options.length <= 1 && state.cats.length) {
    catSel.innerHTML = '<option value="0">全部分类</option>' +
      state.cats.map(c => `<option value="${c.id}">${esc(c.name)}（${c.count}）</option>`).join('');
    catSel.value = String(state.kb.cat);
  }
  $('#kbFilters').innerHTML = KB_FILTERS.map(([k, v]) =>
    `<button data-st="${k}" class="${state.kb.status === k ? 'on' : ''}">${v}</button>`).join('');
  $$('#kbFilters button').forEach(b => b.addEventListener('click', () => {
    state.kb.status = b.dataset.st; state.kb.page = 1; loadKb();
  }));

  try {
    const qs = new URLSearchParams({
      status: state.kb.status, category_id: String(state.kb.cat),
      q: state.kb.q, page: String(state.kb.page), size: String(state.kb.size),
    });
    const data = await api('/api/kb/items?' + qs.toString());
    state.kb.total = data.total;
    $('#kbSub').textContent = `共 ${data.total} 条；草稿经审核后才会对外生效，发布即参与检索`;

    if (!data.items.length) {
      list.innerHTML = emptyBox('没有符合条件的条目', '❏');
      $('#kbPager').innerHTML = '';
      return;
    }
    list.innerHTML = data.items.map(it => `
      <div class="row-card ${it.status === 'published' ? 'tone-ok' : (it.status === 'pending_review' ? 'tone-info' : 'tone-muted')}">
        <div class="row-main">
          <div class="row-title">
            ${statusPill(it.status, it.status_label)}
            <span>${esc(it.question)}</span>
          </div>
          <div class="row-meta">
            <span>#${it.id}</span><span class="sep">·</span>
            <span>v${it.version}</span><span class="sep">·</span>
            <span>${esc(it.category_name || '')}</span><span class="sep">·</span>
            <span>${esc(it.dept || '')}</span><span class="sep">·</span>
            <span>浏览 ${it.views}</span><span class="sep">·</span>
            <span>更新 ${fmtTime(it.updated_at)}</span>
          </div>
        </div>
        <div class="row-actions">
          <button class="mini-btn" data-view="${it.id}">查看</button>
          ${it.status === 'draft' ? `<button class="mini-btn primary" data-submit="${it.id}" data-ver="${it.version}">提交审核</button>` : ''}
          ${it.status === 'pending_review' && state.me.role === 'expert' ? `<button class="mini-btn primary" data-review="${it.id}" data-ver="${it.version}">审核</button>` : ''}
          ${it.status === 'published' && state.me.role !== 'student' ? `<button class="mini-btn" data-archive="${it.id}" data-ver="${it.version}">归档</button>` : ''}
          ${it.status === 'archived' ? `<button class="mini-btn" data-restore="${it.id}" data-ver="${it.version}">恢复</button>` : ''}
          ${['draft', 'pending_review'].includes(it.status) ? `<button class="mini-btn" data-edit="${it.id}">编辑</button>` : ''}
        </div>
      </div>`).join('');

    $$('[data-view]', list).forEach(b => b.addEventListener('click', () => openItem(Number(b.dataset.view))));
    $$('[data-edit]', list).forEach(b => b.addEventListener('click', async () => {
      try { openKbEditor(await api('/api/kb/items/' + b.dataset.edit)); } catch (e) { toast(e.message, true); }
    }));
    $$('[data-submit]', list).forEach(b => b.addEventListener('click', () => kbTransition(b.dataset.submit, 'submit', b.dataset.ver)));
    $$('[data-archive]', list).forEach(b => b.addEventListener('click', () => kbTransition(b.dataset.archive, 'archive', b.dataset.ver)));
    $$('[data-restore]', list).forEach(b => b.addEventListener('click', () => kbTransition(b.dataset.restore, 'restore', b.dataset.ver)));
    $$('[data-review]', list).forEach(b => b.addEventListener('click', () => openReviewModal(Number(b.dataset.review), Number(b.dataset.ver))));

    const pages = Math.max(1, Math.ceil(data.total / state.kb.size));
    $('#kbPager').innerHTML = pages <= 1 ? '' : `
      <button class="ghost-btn" id="pgPrev" ${state.kb.page <= 1 ? 'disabled' : ''}>上一页</button>
      <span style="align-self:center;font-size:12px;color:var(--ink-3)">${state.kb.page} / ${pages}</span>
      <button class="ghost-btn" id="pgNext" ${state.kb.page >= pages ? 'disabled' : ''}>下一页</button>`;
    if (pages > 1) {
      $('#pgPrev').onclick = () => { state.kb.page--; loadKb(); };
      $('#pgNext').onclick = () => { state.kb.page++; loadKb(); };
    }
    refreshMe();
  } catch (e) {
    list.innerHTML = emptyBox(e.message, '⚠');
  }
}

async function kbTransition(id, action, version) {
  const tip = {submit: ['提交审核', '提交后条目进入待审核，审核通过才会对外发布。'],
    archive: ['归档条目', '归档后该条目不再参与检索，学生看不到。'],
    restore: ['恢复为草稿', '恢复后条目回到草稿状态，需要重新编辑并提交审核。']}[action];
  if (!await confirmBox(tip[0], tip[1], tip[0])) return;
  try {
    await api(`/api/kb/items/${id}/${action}`, {method: 'POST', body: {version: Number(version)}});
    toast('操作成功');
    loadKb();
  } catch (e) {
    toast(e.message, true);
    loadKb();
  }
}

function openKbEditor(item) {
  const isNew = !item;
  const box = openModal(`
    <div class="modal-head">
      <div><h3>${isNew ? '新建知识条目' : '编辑条目 #' + item.id}</h3>
        <p class="sub">${isNew ? '先存为草稿，补齐依据后再提交审核' : '仅草稿/待审核可编辑；保存后版本号 +1'}</p></div>
      <button class="modal-close" data-close>×</button>
    </div>
    <div class="field-row">
      <div class="field">
        <label>事务分类 *</label>
        <select id="fCat">${state.cats.map(c => `<option value="${c.id}" ${item && item.category_id === c.id ? 'selected' : ''}>${esc(c.name)}</option>`).join('')}</select>
      </div>
      <div class="field">
        <label>关键词（逗号分隔）</label>
        <input type="text" id="fTags" maxlength="120" value="${esc(item ? (item.tags || []).join(',') : '')}" placeholder="补考,缓考,成绩">
      </div>
    </div>
    <div class="field">
      <label>问题（学生视角的一句话）*</label>
      <input type="text" id="fQuestion" maxlength="120" value="${esc(item ? item.question : '')}" placeholder="例如：期末生病不能考试，怎么申请缓考？">
    </div>
    <div class="field">
      <label>答复正文 *</label>
      <textarea id="fAnswer" rows="6" maxlength="2000" placeholder="写清楚适用条件、时间节点、办理方式与例外情况">${esc(item ? item.answer : '')}</textarea>
      <div class="help">至少 30 个字；不要写“请咨询辅导员”这类空话</div>
    </div>
    <div class="field">
      <label>办理步骤（每行一步）</label>
      <textarea id="fSteps" rows="4" maxlength="1200" placeholder="1. 登录网上办事大厅提交申请&#10;2. 学院辅导员审批&#10;3. 教务处审核">${esc(item ? (item.steps || []).join('\n') : '')}</textarea>
    </div>
    <div class="field-row">
      <div class="field"><label>责任部门</label><input type="text" id="fDept" maxlength="60" value="${esc(item ? item.dept : '')}" placeholder="教务处学籍科"></div>
      <div class="field"><label>办理渠道</label><input type="text" id="fChannel" maxlength="80" value="${esc(item ? item.channel : '')}" placeholder="网上办事大厅 / 行政楼 205"></div>
    </div>
    <div class="field">
      <label>政策依据</label>
      <input type="text" id="fBasis" maxlength="200" value="${esc(item ? item.basis : '')}" placeholder="《宁波大学普通全日制本科生学籍管理规定》第 X 条">
    </div>
    <div class="field">
      <label>来源说明</label>
      <input type="text" id="fSource" maxlength="400" value="${esc(item ? item.source_note : '')}" placeholder="来源：教务处官网通知 + 链接；或“教学模拟整理”">
    </div>
    <div class="modal-foot">
      <button class="ghost-btn" data-close>取消</button>
      <button class="primary-btn" id="fSave">${isNew ? '保存草稿' : '保存修改'}</button>
    </div>`, 'wide');

  $('#fSave', box).addEventListener('click', async () => {
    const body = {
      category_id: Number($('#fCat', box).value),
      question: $('#fQuestion', box).value.trim(),
      answer: $('#fAnswer', box).value.trim(),
      steps: $('#fSteps', box).value.trim(),
      dept: $('#fDept', box).value.trim(),
      channel: $('#fChannel', box).value.trim(),
      basis: $('#fBasis', box).value.trim(),
      tags: $('#fTags', box).value.trim(),
      source_note: $('#fSource', box).value.trim(),
    };
    if (body.question.length < 6) { toast('问题至少 6 个字', true); return; }
    if (body.answer.length < 30) { toast('答复至少 30 个字', true); return; }
    if (!isNew) body.version = item.version;
    const btn = $('#fSave', box);
    btn.disabled = true; btn.textContent = '保存中…';
    try {
      const saved = isNew
        ? await api('/api/kb/items', {method: 'POST', body})
        : await api('/api/kb/items/' + item.id, {method: 'PUT', body});
      closeModal();
      toast(isNew ? '已保存草稿 #' + saved.id : '已保存，当前 v' + saved.version);
      loadKb();
    } catch (e) {
      toast(e.message, e.code !== 'conflict');
      if (e.code === 'conflict') loadKb();
      btn.disabled = false; btn.textContent = isNew ? '保存草稿' : '保存修改';
    }
  });
}

/* ---------------------------------------------------------------- 待审核 */
async function loadReview() {
  const list = $('#reviewList');
  loading(list, 3);
  try {
    const data = await api('/api/kb/items?status=pending_review&page=1&size=100');
    state.review = data.items;
    const mine = data.items.filter(x => x.author_name === state.me.name).length;
    $('#reviewBanner').innerHTML = mine > 0
      ? `<div class="banner info">有 ${mine} 条是你自己提交的，按交叉审核规则不能由你审核，请让另一位审核专家处理。</div>` : '';
    if (!data.items.length) { list.innerHTML = emptyBox('没有待审核的条目，审核队列是空的', '⚖'); return; }
    list.innerHTML = data.items.map(it => `
      <div class="row-card tone-info">
        <div class="row-main">
          <div class="row-title"><span class="pill info">待审核</span><span>${esc(it.question)}</span></div>
          <div class="row-desc">${esc(String(it.answer).slice(0, 110))}…</div>
          <div class="row-meta">
            <span>#${it.id}</span><span class="sep">·</span><span>v${it.version}</span><span class="sep">·</span>
            <span>${esc(it.category_name || '')}</span><span class="sep">·</span>
            <span>提交人 ${esc(it.author_name || '—')}</span><span class="sep">·</span>
            <span>${fmtTime(it.updated_at)}</span>
          </div>
        </div>
        <div class="row-actions">
          <button class="mini-btn" data-view="${it.id}">查看</button>
          <button class="mini-btn primary" data-review="${it.id}" data-ver="${it.version}" ${it.author_name === state.me.name ? 'disabled title="不能审核自己提交的条目"' : ''}>审核</button>
        </div>
      </div>`).join('');
    $$('[data-view]', list).forEach(b => b.addEventListener('click', () => openItem(Number(b.dataset.view))));
    $$('[data-review]', list).forEach(b => b.addEventListener('click', () => openReviewModal(Number(b.dataset.review), Number(b.dataset.ver))));
    $('#reviewRefresh').onclick = loadReview;
  } catch (e) {
    list.innerHTML = emptyBox(e.message, '⚠');
  }
}

async function openReviewModal(id, version) {
  try {
    const it = await api('/api/kb/items/' + id);
    const box = openModal(`
      <div class="modal-head">
        <div><span class="cat-badge">${esc(it.category_name)}</span><h3 style="margin-top:6px">${esc(it.question)}</h3>
          <p class="sub">#${it.id} · v${it.version} · 提交人 ${esc(it.author_name || '—')}</p></div>
        <button class="modal-close" data-close>×</button>
      </div>
      <div class="answer-text" style="margin-top:10px">${String(it.answer).split(/\n+/).filter(Boolean).map(p => `<p>${esc(p)}</p>`).join('')}</div>
      ${(it.steps || []).length ? `<div class="steps-box"><h4>办理步骤</h4>${it.steps.map((s, i) => `<div class="step"><span class="n">${i + 1}</span><span class="t">${esc(String(s).replace(/^\d+[.、]\s*/, ''))}</span></div>`).join('')}</div>` : ''}
      <div class="meta-grid">
        <div class="meta-item"><span class="k">责任部门</span><span>${esc(it.dept || '—')}</span></div>
        <div class="meta-item"><span class="k">办理渠道</span><span>${esc(it.channel || '—')}</span></div>
        <div class="meta-item wide"><span class="k">政策依据</span><span>${esc(it.basis || '—')}</span></div>
        <div class="meta-item wide"><span class="k">来源说明</span><span>${linkify(it.source_note || '—')}</span></div>
      </div>
      <div class="field" style="margin-top:12px">
        <label>审核意见（驳回时必填）</label>
        <textarea id="rvNote" rows="3" maxlength="300" placeholder="例如：政策依据需补充文件名称与条款；办理地点与官网不一致。"></textarea>
      </div>
      <div class="modal-foot">
        <button class="ghost-btn" data-close>取消</button>
        <button class="ghost-btn" id="rvReject">驳回</button>
        <button class="primary-btn" id="rvApprove">通过并发布</button>
      </div>`, 'wide');
    const submit = async (action) => {
      const note = $('#rvNote', box).value.trim();
      if (action === 'reject' && !note) { toast('驳回时需要填写审核意见', true); return; }
      try {
        await api(`/api/kb/items/${id}/review`, {method: 'POST', body: {version, action, note}});
        closeModal(); toast(action === 'approve' ? '已通过并发布' : '已驳回，退回草稿'); loadReview(); refreshMe();
      } catch (e) { toast(e.message, true); }
    };
    $('#rvApprove', box).addEventListener('click', () => submit('approve'));
    $('#rvReject', box).addEventListener('click', () => submit('reject'));
  } catch (e) { toast(e.message, true); }
}

/* ---------------------------------------------------------------- 收藏 */
async function loadBookmarks() {
  const list = $('#bookmarkList');
  loading(list, 3);
  try {
    const items = await api('/api/bookmarks');
    if (!items.length) { list.innerHTML = emptyBox('还没有收藏，看到有用的口径点 ☆ 即可', '★'); return; }
    list.innerHTML = items.map(it => `
      <div class="row-card tone-ok">
        <div class="row-main">
          <div class="row-title"><span class="pill ok">${esc(it.category_name)}</span><span>${esc(it.question)}</span></div>
          <div class="row-desc">${esc(String(it.answer).slice(0, 100))}…</div>
          <div class="row-meta"><span>v${it.version}</span><span class="sep">·</span><span>${esc(it.dept || '')}</span><span class="sep">·</span><span>更新 ${fmtTime(it.updated_at)}</span></div>
        </div>
        <div class="row-actions"><button class="mini-btn" data-view="${it.id}">查看</button></div>
      </div>`).join('');
    $$('[data-view]', list).forEach(b => b.addEventListener('click', () => openItem(Number(b.dataset.view))));
  } catch (e) { list.innerHTML = emptyBox(e.message, '⚠'); }
}

/* ---------------------------------------------------------------- 运行数据 */
function bindStats() {
  $('#statsRefresh').addEventListener('click', loadStats);
  $('#exportMissed').addEventListener('click', () => { location.href = '/api/stats/missed.csv'; });
}

function donut(parts, centerLabel, centerValue) {
  const total = parts.reduce((a, p) => a + p.n, 0) || 1;
  let acc = 0;
  const stops = parts.map(p => {
    const from = acc / total * 360;
    acc += p.n;
    const to = acc / total * 360;
    return `${p.color} ${from.toFixed(1)}deg ${to.toFixed(1)}deg`;
  }).join(', ');
  return `<div class="donut-wrap">
    <div class="donut" style="background:conic-gradient(${stops})">
      <div class="center"><b>${centerValue}</b><span>${centerLabel}</span></div>
    </div>
    <div class="legend">${parts.map(p => `<div><i style="background:${p.color}"></i>${p.label}<span class="n">${p.n}</span></div>`).join('')}</div>
  </div>`;
}

async function loadStats() {
  const area = $('#statsArea');
  area.innerHTML = '<div class="skel skel-card"></div><div class="skel skel-card"></div>';
  try {
    const s = await api('/api/stats/overview');
    const tk = s.tickets;
    const trendMax = Math.max(1, ...s.trend.map(d => d.asks));
    const catMax = Math.max(1, ...s.categories.map(c => c.total));
    const ratingTotal = s.ratings.reduce((a, r) => a + r.count, 0) || 1;

    area.innerHTML = `
      <div class="kpi-grid">
        <div class="kpi accent"><div class="top"><span class="k">近 7 天命中率</span><span class="ico">%</span></div>
          <div class="v">${s.hit_rate_7d}<small>%</small></div><div class="note">${s.hits_7d} / ${s.asks_7d} 次提问命中已发布口径</div></div>
        <div class="kpi"><div class="top"><span class="k">知识条目</span><span class="ico">❏</span></div>
          <div class="v">${s.items.published}<small> 已发布</small></div><div class="note">草稿 ${s.items.draft} · 待审核 ${s.items.pending_review} · 归档 ${s.items.archived}</div></div>
        <div class="kpi"><div class="top"><span class="k">待处理工单</span><span class="ico">▤</span></div>
          <div class="v">${tk.pending + tk.accepted}<small> 个</small></div><div class="note">待受理 ${tk.pending} · 处理中 ${tk.accepted} · 超 48h ${s.slow_tickets}</div></div>
        <div class="kpi"><div class="top"><span class="k">平均满意度</span><span class="ico">★</span></div>
          <div class="v">${s.avg_rating || '—'}<small> / 5</small></div><div class="note">${s.rated_count} 个工单已评价 · 平均答复 ${s.avg_response_hours} 小时</div></div>
      </div>

      <div class="dash-top">
        <div class="panel">
          <h3>工单状态分布 <span class="tag">共 ${tk.pending + tk.accepted + tk.answered + tk.closed + tk.cancelled} 个</span></h3>
          ${donut([
            {label: '待受理', n: tk.pending, color: '#d79a2c'},
            {label: '处理中', n: tk.accepted, color: '#3f7ba6'},
            {label: '已答复', n: tk.answered, color: '#16805c'},
            {label: '已关闭', n: tk.closed, color: '#9fb2a9'},
            {label: '已取消', n: tk.cancelled, color: '#d9e2dd'},
          ], '工单总数', tk.pending + tk.accepted + tk.answered + tk.closed + tk.cancelled)}
        </div>
        <div class="panel">
          <h3>近 7 天问答趋势 <span class="tag">深色为命中，浅色为总提问</span></h3>
          <div class="trend">
            ${s.trend.map(d => `<div class="col">
              <div class="bars">
                <div class="b" style="height:${Math.round(d.asks / trendMax * 100)}%" title="提问 ${d.asks}"></div>
                <div class="b hit" style="height:${Math.round(d.hits / trendMax * 100)}%" title="命中 ${d.hits}"></div>
              </div>
              <span class="val">${d.asks}</span><span class="lbl">${d.label}</span></div>`).join('')}
          </div>
        </div>
      </div>

      <div class="grid-2" style="margin-bottom:12px">
        <div class="panel">
          <h3>各分类条目数 <span class="tag">深色段为已发布</span></h3>
          ${s.categories.map(c => `<div class="bar-row">
            <span class="name" title="${esc(c.name)}">${esc(c.name)}</span>
            <div class="bar-track"><div class="bar-fill" style="width:${Math.round(c.published / catMax * 100)}%"></div></div>
            <span class="bar-num">${c.published}/${c.total}</span></div>`).join('')}
        </div>
        <div class="panel">
          <h3>满意度分布 <span class="tag">共 ${ratingTotal} 条评价</span></h3>
          ${s.ratings.map(r => `<div class="bar-row">
            <span class="name">${'★'.repeat(r.star)}</span>
            <div class="bar-track"><div class="bar-fill" style="width:${Math.round(r.count / ratingTotal * 100)}%"></div></div>
            <span class="bar-num">${r.count}</span></div>`).join('')}
          <div style="margin-top:12px;padding-top:12px;border-top:1px dashed var(--line)">
            <h3 style="font-size:12px;margin-bottom:8px">最近操作</h3>
            <div class="tl">${s.events.slice(0, 6).map(e => `<div class="tl-item"><span class="who">${esc(e.actor)}</span>
              <span class="when">${fmtTime(e.at)}</span><span class="what">${esc(e.action)} · ${esc(e.detail)}</span></div>`).join('')}</div>
          </div>
        </div>
      </div>

      <div class="grid-2">
        <div class="panel">
          <h3>被问得最多的口径</h3>
          <table class="tbl"><thead><tr><th>问题</th><th class="num">命中</th><th class="num">浏览</th></tr></thead>
            <tbody>${s.top_items.map(i => `<tr><td><button class="link-btn" data-item="${i.id}">${esc(i.question)}</button></td>
              <td class="num">${i.asks}</td><td class="num">${i.views}</td></tr>`).join('')}</tbody></table>
        </div>
        <div class="panel">
          <h3>今日运行 <span class="tag">实时</span></h3>
          <table class="tbl"><tbody>
            <tr><td>今日提问</td><td class="num">${s.today_asks}</td></tr>
            <tr><td>近 7 天高风险兜底</td><td class="num">${s.risk_7d}</td></tr>
            <tr><td>注册用户</td><td class="num">${s.users}</td></tr>
            <tr><td>收藏总数</td><td class="num">${s.bookmarks}</td></tr>
            <tr><td>已答复工单</td><td class="num">${tk.answered}</td></tr>
            <tr><td>已关闭工单</td><td class="num">${tk.closed}</td></tr>
          </tbody></table>
        </div>
      </div>`;

    $$('[data-item]', area).forEach(b => b.addEventListener('click', () => openItem(Number(b.dataset.item))));
  } catch (e) {
    area.innerHTML = emptyBox(e.message, '⚠');
  }
}

/* ---------------------------------------------------------------- 启动 */
boot();
