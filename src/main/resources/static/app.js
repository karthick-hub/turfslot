// TurfSlot client. Plain JS, no build step. Talks only to the Spring Boot REST API.
// Login is kept per browser tab (sessionStorage), so two tabs = two different players.

const $ = (s, el = document) => el.querySelector(s);
const screen = $('#screen');
const state = { date: null, turfs: [], pollTimer: null, tickTimer: null };
const me = () => JSON.parse(sessionStorage.getItem('me') || 'null');

// ---------- helpers ----------
const rupee = v => '₹' + Number(v).toLocaleString('en-IN', { maximumFractionDigits: 2 });
const esc = s => String(s ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const iso = d => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
const fmtTime = t => { const [h, m] = t.split(':').map(Number); const ap = h >= 12 ? 'PM' : 'AM'; return `${(h % 12) || 12}${m ? ':' + String(m).padStart(2, '0') : ''} ${ap}`; };
const fmtDate = s => new Date(s + 'T00:00').toLocaleDateString('en-IN', { weekday: 'short', day: 'numeric', month: 'short' });
const COLORS = ['#0f7b5f', '#2b5fab', '#b26a00', '#8e44ad', '#c0392b', '#16a085', '#d35400'];
const avatar = (name, id) => `<div class="av" style="background:${COLORS[id % COLORS.length]}">${esc(name[0] || '?')}</div>`;
const TURF_LOOK = [['#0f7b5f', '#14a37f', '⚽'], ['#1d4f91', '#2f7ad1', '🏏'], ['#7a3e9d', '#a35fd0', '🏟️'], ['#9c4a00', '#d97a1e', '⚽']];

async function api(method, path, body, extraHeaders = {}) {
  const headers = { 'Content-Type': 'application/json', ...extraHeaders };
  const u = me();
  if (u) headers.Authorization = 'Bearer ' + u.token;
  const res = await fetch(path, { method, headers, body: body ? JSON.stringify(body) : undefined });
  let data = null;
  try { data = await res.json(); } catch { /* empty body */ }
  if (res.status === 401 && u && !path.startsWith('/api/auth')) { logout(); throw new Error('Session expired, please log in again'); }
  if (!res.ok) {
    const msg = data?.fieldErrors ? Object.values(data.fieldErrors).join(', ') : (data?.message || `Error ${res.status}`);
    const err = new Error(msg); err.status = res.status; err.retryAfter = res.headers.get('Retry-After'); throw err;
  }
  return data;
}

function toast(msg, kind = '') {
  const t = $('#toast'); t.textContent = msg; t.className = kind; t.hidden = false;
  clearTimeout(toast.t); toast.t = setTimeout(() => t.hidden = true, 3200);
}
function sheet(html) { $('#sheet').innerHTML = '<div class="grab"></div>' + html; $('#sheet').hidden = false; $('#sheet-bg').hidden = false; }
function closeSheet() { $('#sheet').hidden = true; $('#sheet-bg').hidden = true; }
$('#sheet-bg').onclick = closeSheet;
function stopTimers() { clearInterval(state.pollTimer); clearInterval(state.tickTimer); }

// ---------- routing ----------
function go(route) { location.hash = route; }
window.addEventListener('hashchange', render);
document.querySelectorAll('#tabs button').forEach(b => b.onclick = () => go(b.dataset.go));

function render() {
  stopTimers(); closeSheet();
  const [route, arg] = (location.hash.slice(1) || 'home').split('/');
  if (!me()) { $('#tabs').hidden = true; return loginScreen(); }
  $('#tabs').hidden = false;
  document.querySelectorAll('#tabs button').forEach(b => b.classList.toggle('on', b.dataset.go === route || (route === 'turf' && b.dataset.go === 'home') || (route === 'game' && b.dataset.go === 'games')));
  screen.scrollTop = 0;
  if (route === 'turf') return turfScreen(Number(arg));
  if (route === 'game') return gameScreen(Number(arg));
  if (route === 'games') return gamesScreen();
  if (route === 'profile') return profileScreen();
  return homeScreen();
}

// ---------- login: phone number -> WhatsApp OTP -> (name, first time only) ----------
function finishLogin(r, phone) {
  sessionStorage.setItem('me', JSON.stringify({ token: r.accessToken, id: r.userId, role: r.role, name: r.name || 'Player', phone }));
  const pending = sessionStorage.getItem('pendingInvite');
  if (pending) { sessionStorage.removeItem('pendingInvite'); return joinWithCode(pending); }
  location.hash === '#home' ? render() : go('home');
}

function loginScreen() {
  screen.innerHTML = `
  <div class="login">
    <div class="logo">⚽</div>
    <h1>TurfSlot</h1>
    <div class="info">Book a turf. Split the cost. Play.</div>
    <form id="f">
      <div class="field"><label>Mobile number</label>
        <div class="phone-in"><span>+91</span><input name="phone" inputmode="numeric" maxlength="10" pattern="[6-9][0-9]{9}" placeholder="10-digit mobile number" required autofocus></div></div>
      <button class="btn" id="send">Get OTP</button>
    </form>
    <p class="info center" style="font-size:12px">We'll send a 6-digit code to your phone. New here? Same button; we'll create your account.</p>
    <div class="card" style="margin-top:18px">
      <div class="info"><b>Try it with a demo player.</b> Open a second browser tab and log in as a friend to play together.</div>
      <div class="demo">${['Karthick:9000000001', 'Arun:9000000002', 'Bala:9000000003', 'Chandru:9000000004', 'Dinesh:9000000005']
        .map(x => { const [n, p] = x.split(':'); return `<button data-p="${p}">${n}</button>`; }).join('')}</div>
    </div>
  </div>`;
  screen.querySelectorAll('.demo button').forEach(b => b.onclick = () => { $('[name=phone]').value = b.dataset.p; $('#f').requestSubmit(); });
  $('#f').onsubmit = async e => {
    e.preventDefault();
    const phone = $('[name=phone]').value.trim();
    $('#send').disabled = true;
    try { otpScreen(phone, await api('POST', '/api/auth/otp/send', { phone })); }
    catch (err) { $('#send').disabled = false; toast(err.message, 'bad'); }
  };
}

function otpScreen(phone, sent) {
  let left = sent.resendAfterSeconds;
  screen.innerHTML = `
  <div class="login">
    <button class="link" id="chg">← Change number</button>
    <h1 style="font-size:24px;margin-top:18px">Enter the code</h1>
    <div class="info">${sent.demoCode ? 'Code for' : 'Sent by ' + esc(sent.channel || 'SMS') + ' to'} <b>+91 ${esc(phone.slice(0, 5))} ${esc(phone.slice(5))}</b>. It expires in ${Math.round(sent.expiresInSeconds / 60)} minutes.</div>
    ${sent.demoCode ? `<div class="banner warn" style="margin-top:14px"><span class="e">🧪</span><div><b>Demo site:</b> no SMS or WhatsApp is sent here, so here's your code: <b style="letter-spacing:2px">${esc(sent.demoCode)}</b>. <button class="link" id="fill">Fill it</button></div></div>` : ''}
    <form id="f">
      <div class="field"><input name="code" class="otp" inputmode="numeric" autocomplete="one-time-code" maxlength="6" pattern="[0-9]{6}" placeholder="••••••" required autofocus></div>
      <div class="field" id="nameField" hidden><label>Welcome! What's your name?</label><input name="name" maxlength="60" placeholder="Your name"></div>
      <button class="btn" id="go">Verify &amp; continue</button>
    </form>
    <p class="info center"><button class="link" id="resend" disabled>Resend code in <span id="cd">${left}</span>s</button></p>
  </div>`;
  $('#chg').onclick = () => loginScreen();
  $('#fill') && ($('#fill').onclick = () => { $('[name=code]').value = sent.demoCode; $('#f').requestSubmit(); });
  clearInterval(state.tickTimer);
  state.tickTimer = setInterval(() => {
    left--;
    if (left > 0) { const c = $('#cd'); if (c) c.textContent = left; return; }
    clearInterval(state.tickTimer);
    const b = $('#resend'); if (!b) return;
    b.disabled = false; b.textContent = 'Resend code';
    b.onclick = async () => {
      try { otpScreen(phone, await api('POST', '/api/auth/otp/send', { phone })); toast('New code sent', 'ok'); }
      catch (err) { toast(err.message, 'bad'); }
    };
  }, 1000);
  const code = $('[name=code]');
  code.oninput = () => { code.value = code.value.replace(/\D/g, ''); if (code.value.length === 6 && $('#nameField').hidden) $('#f').requestSubmit(); };
  $('#f').onsubmit = async e => {
    e.preventDefault();
    $('#go').disabled = true;
    const name = $('[name=name]').value.trim();
    try {
      const r = await api('POST', '/api/auth/otp/verify', { phone, code: code.value, name: name || null });
      clearInterval(state.tickTimer);
      finishLogin(r, phone);
    } catch (err) {
      $('#go').disabled = false;
      if (err.status === 428) {   // right code, new number: ask for a name, then verify again
        $('#nameField').hidden = false; $('[name=name]').required = true; $('[name=name]').focus();
        $('#go').textContent = 'Create account';
      } else { toast(err.message, 'bad'); code.select(); }
    }
  };
}
function logout() { sessionStorage.removeItem('me'); stopTimers(); location.hash = ''; render(); }

// ---------- home: dates + turfs ----------
async function homeScreen() {
  const days = [...Array(7)].map((_, i) => { const d = new Date(); d.setDate(d.getDate() + i); return d; });
  state.date ||= iso(days[0]);
  screen.innerHTML = `
  <div class="top">
    <div class="hello"><div><div class="loc">📍 Coimbatore</div><h1>Hi ${esc(me().name)} 👋</h1></div></div>
    <div class="sub">Find a turf for your gang</div>
  </div>
  <form class="invite" id="inv"><input id="code" placeholder="Got an invite code? Enter it here" maxlength="8"><button class="btn small">Join</button></form>
  <div class="sec" style="margin-top:30px"><h3>Pick a day</h3></div>
  <div class="dates">${days.map((d, i) => {
    const wk = d.getDay() === 0 || d.getDay() === 6;
    return `<button class="date ${iso(d) === state.date ? 'on' : ''}" data-d="${iso(d)}">${i === 0 ? 'Today' : d.toLocaleDateString('en-IN', { weekday: 'short' })}<b>${d.getDate()}</b>${wk ? '<span class="wk">PEAK EVE</span>' : '&nbsp;'}</button>`;
  }).join('')}</div>
  <div class="sec"><h3>Turfs near you</h3><div id="list"><div class="skel"></div><div class="skel"></div></div></div>`;
  $('#inv').onsubmit = e => { e.preventDefault(); const c = $('#code').value.trim().toUpperCase(); if (c) joinWithCode(c); };
  screen.querySelectorAll('.date').forEach(b => b.onclick = () => { state.date = b.dataset.d; homeScreen(); });
  try {
    state.turfs = await api('GET', '/api/turfs');
    const freeCounts = await Promise.all(state.turfs.map(t => api('GET', `/api/turfs/${t.id}/slots?date=${state.date}`)
      .then(s => s.filter(x => x.status === 'AVAILABLE' && !isPast(x)).length).catch(() => 0)));
    if (!$('#list')) return;   // user already left this screen
    $('#list').innerHTML = state.turfs.map((t, i) => {
      const [c1, c2, emo] = TURF_LOOK[i % TURF_LOOK.length];
      return `<div class="turf" data-id="${t.id}" style="cursor:pointer">
        <div class="img" style="background:linear-gradient(135deg,${c1},${c2})"><span class="emoji">${emo}</span><span class="rating">★ ${(4.2 + (t.id % 7) / 10).toFixed(1)}</span></div>
        <div class="body"><div><div class="name">${esc(t.name)}</div><div class="meta">${esc(t.location)}</div>
          <div class="meta" style="color:${freeCounts[i] ? 'var(--g)' : 'var(--red)'}">${freeCounts[i] ? freeCounts[i] + ' slots free' : 'Fully booked'}</div></div>
          <div class="from">from<b>${rupee(t.basePricePerHour)}</b>per hour</div></div></div>`;
    }).join('') || '<div class="info">No turfs yet.</div>';
    screen.querySelectorAll('.turf').forEach(c => c.onclick = () => go('turf/' + c.dataset.id));
  } catch (err) { toast(err.message, 'bad'); }
}

function isPast(slot) {
  const start = new Date(`${slot.date}T${slot.startTime}`);
  return start.getTime() < Date.now();
}

// ---------- turf: slot grid ----------
async function turfScreen(turfId) {
  const turf = state.turfs.find(t => t.id === turfId) || await api('GET', `/api/turfs/${turfId}`);
  screen.innerHTML = `
  <div class="top slim"><button class="back" onclick="history.back()">←</button><div><h1 style="font-size:18px">${esc(turf.name)}</h1><div class="sub">${esc(turf.location)}</div></div></div>
  <div class="dates" style="padding-top:12px" id="dstrip"></div>
  <div class="sec" style="margin-top:12px">
    <h3>Available slots · ${fmtDate(state.date)}</h3>
    <div class="legend"><span><i style="background:#fff;border:1px solid #ccc"></i>Free</span><span><i style="background:#f0f2f5"></i>Booked</span><span><i style="background:var(--amb)"></i>Peak 1.3x</span></div>
    <div class="slots" id="grid"><div class="skel" style="grid-column:1/-1"></div></div>
  </div>`;
  const days = [...Array(7)].map((_, i) => { const d = new Date(); d.setDate(d.getDate() + i); return d; });
  $('#dstrip').innerHTML = days.map((d, i) => `<button class="date ${iso(d) === state.date ? 'on' : ''}" data-d="${iso(d)}">${i === 0 ? 'Today' : d.toLocaleDateString('en-IN', { weekday: 'short' })}<b>${d.getDate()}</b>&nbsp;</button>`).join('');
  screen.querySelectorAll('#dstrip .date').forEach(b => b.onclick = () => { state.date = b.dataset.d; turfScreen(turfId); });
  const slots = await api('GET', `/api/turfs/${turfId}/slots?date=${state.date}`);
  if (!$('#grid')) return;
  $('#grid').innerHTML = slots.map(s => {
    const past = isPast(s), free = s.status === 'AVAILABLE' && !past;
    const peak = Number(s.price) > Number(turf.basePricePerHour) * (hours(s) + 0.001);
    const cls = past ? 'past' : free ? 'free' : 'taken';
    return `<button class="slot ${cls} ${peak ? 'peak' : ''}" data-id="${s.id}" ${free ? '' : 'disabled'}>
      ${peak && free ? '<span class="tag">PEAK</span>' : ''}
      <div class="t">${fmtTime(s.startTime)}</div><div class="p">${past ? 'Over' : free ? rupee(s.price) : s.status === 'HELD' ? 'On hold' : 'Booked'}</div></button>`;
  }).join('') || '<div class="info">No slots on this day.</div>';
  screen.querySelectorAll('.slot.free').forEach(b => b.onclick = () => holdSheet(turf, slots.find(s => s.id === Number(b.dataset.id))));
}
const hours = s => { const [a, b] = [s.startTime, s.endTime].map(t => { const [h, m] = t.split(':').map(Number); return h + m / 60; }); return b - a; };

function holdSheet(turf, slot) {
  let min = 6, max = 10;
  const draw = () => {
    const share = Math.ceil(Number(slot.price) / max * 100) / 100;
    sheet(`
      <h2>${esc(turf.name)}</h2>
      <div class="info">${fmtDate(slot.date)} · ${fmtTime(slot.startTime)} – ${fmtTime(slot.endTime)}</div>
      <div class="stepper"><div>Players needed<div class="info">Game happens only if at least this many pay</div></div>
        <div class="ctl"><button data-k="min" data-d="-1">−</button><b>${min}</b><button data-k="min" data-d="1">+</button></div></div>
      <div class="stepper"><div>Team size<div class="info">Cost is split this many ways</div></div>
        <div class="ctl"><button data-k="max" data-d="-1">−</button><b>${max}</b><button data-k="max" data-d="1">+</button></div></div>
      <div class="summary">
        <div><span>Slot price</span><span>${rupee(slot.price)}</span></div>
        <div><span>Split between</span><span>${max} players</span></div>
        <div class="tot"><span>Each player pays</span><span>${rupee(share)}</span></div>
      </div>
      <div class="info" style="margin-bottom:12px">⏳ We hold this slot for <b>15 minutes</b>. Share the invite code. The booking is confirmed only when the full amount is paid, otherwise it's released and everyone is refunded.</div>
      <button class="btn" id="hold">Hold slot · nobody pays yet</button>`);
    $('#sheet').querySelectorAll('.ctl button').forEach(b => b.onclick = () => {
      const d = Number(b.dataset.d);
      if (b.dataset.k === 'min') min = Math.min(Math.max(2, min + d), max); else max = Math.min(30, Math.max(min, max + d));
      draw();
    });
    $('#hold').onclick = async () => {
      $('#hold').disabled = true;
      try {
        const b = await api('POST', '/api/bookings', { slotId: slot.id, minPlayers: min, maxPlayers: max });
        closeSheet(); toast('Slot held for 15 minutes. Share the code!', 'ok'); go('game/' + b.id);
      } catch (err) {
        $('#hold').disabled = false;
        toast(err.status === 429 ? `Too many hold attempts. Try again in ${Math.ceil((err.retryAfter || 60) / 60)} min.` : err.message, 'bad');
        if (err.status === 409) { closeSheet(); turfScreen(turf.id); }
      }
    };
  };
  draw();
}

// ---------- join with invite code ----------
async function joinWithCode(code) {
  try {
    const b = await api('POST', '/api/bookings/join', { inviteCode: code });
    toast("You're in! Pay your share to lock it.", 'ok'); go('game/' + b.id);
  } catch (err) {
    if (err.status === 409 && /full|waitlist|no longer open/i.test(err.message)) {
      sheet(`<h2>This game is already full 😕</h2><div class="info" style="margin:6px 0 16px">${esc(err.message)}<br>Join the waitlist. If someone drops out, you get their spot and we'll notify you.</div>
        <button class="btn" id="wl">Join waitlist</button>`);
      $('#wl').onclick = async () => {
        try { const r = await api('POST', '/api/bookings/waitlist', { inviteCode: code }); closeSheet(); toast(`You're #${r.position} on the waitlist`, 'ok'); }
        catch (e2) { toast(e2.message, 'bad'); }
      };
    } else toast(err.message, 'bad');
  }
}

// ---------- game screen ----------
async function gameScreen(id) {
  screen.innerHTML = `<div class="top slim"><button class="back" onclick="go('games')">←</button><h1 style="font-size:18px">Your game</h1></div><div class="sec" style="margin-top:14px"><div class="skel"></div><div class="skel"></div></div>`;
  let lastKey = '';
  const load = async () => {
    let g;
    try { g = await api('GET', `/api/games/${id}`); } catch (err) { toast(err.message, 'bad'); return stopTimers(); }
    const key = JSON.stringify(g);
    if (key === lastKey) return;
    if (lastKey && g.status === 'CONFIRMED' && !lastKey.includes('"status":"CONFIRMED"')) toast('🎉 Fully paid. Game confirmed!', 'ok');
    lastKey = key;
    drawGame(g);
  };
  await load();
  state.pollTimer = setInterval(load, 3000);   // see teammates' payments appear live
}

function drawGame(g) {
  const pct = Math.min(100, g.collected / g.total * 100);
  const active = g.players.filter(p => (g.status === 'CONFIRMED' ? ['PAID', 'DROP_REQUESTED'] : ['JOINED', 'PAID', 'DROP_REQUESTED']).includes(p.status));
  const mine = g.players.filter(p => p.userId === me().id).pop();
  const swapOffer = g.status === 'CONFIRMED' && g.myStatus === 'JOINED';
  const iPaid = g.myStatus === 'PAID' || g.myStatus === 'DROP_REQUESTED';
  const paidCount = g.players.filter(p => p.status === 'PAID' || p.status === 'DROP_REQUESTED').length;
  const myShare = swapOffer ? Number(mine.shareAmount) : Math.min(Number(g.shareAmount), Number(g.remaining));
  const gameStart = new Date(`${g.date}T${g.startTime}`);
  const hoursLeft = (gameStart - Date.now()) / 36e5;
  const refundPct = g.status === 'HELD' ? 100 : hoursLeft >= 24 ? 100 : hoursLeft >= 6 ? 50 : 0;

  let banner = '';
  if (g.status === 'HELD') banner = `<div class="banner warn"><span class="e">⏳</span><div>Slot on hold. <b>${rupee(g.remaining)}</b> more needed in <span class="timer" id="timer">--:--</span> or the slot is released and everyone is refunded.</div></div>`;
  if (g.status === 'CONFIRMED' && !swapOffer) banner = `<div class="banner ok"><span class="e">✅</span><div><b>Game on!</b> Fully paid. See you at ${esc(g.turfName)} on ${fmtDate(g.date)}, ${fmtTime(g.startTime)}.</div></div>`;
  if (g.status === 'EXPIRED') banner = `<div class="banner bad"><span class="e">⌛</span><div>Time ran out before the full amount was paid. The slot was released and every payment is being refunded.</div></div>`;
  if (g.status === 'CANCELLED') banner = `<div class="banner bad"><span class="e">🚫</span><div>The captain cancelled this game. Refunds follow the cancellation policy.</div></div>`;
  if (g.myStatus === 'DROP_REQUESTED') banner += `<div class="banner warn"><span class="e">🔄</span><div>You asked to leave. As soon as a waitlisted player pays your share, you're out and refunded. Until then you're still in.</div></div>`;
  if (g.myStatus === 'JOINED' && g.status === 'CONFIRMED') banner += `<div class="banner warn"><span class="e">🎟️</span><div>A spot opened up for you! Pay ${rupee(myShare)} within 10 minutes to take it. The player leaving gets refunded.</div></div>`;

  const empty = Math.max(0, g.maxPlayers - active.length);
  screen.innerHTML = `
  <div class="top slim"><button class="back" onclick="go('games')">←</button>
    <div style="flex:1"><h1 style="font-size:18px">${esc(g.turfName)}</h1><div class="sub">${fmtDate(g.date)} · ${fmtTime(g.startTime)} – ${fmtTime(g.endTime)}</div></div>
    <span class="pill ${g.status}">${g.status}</span></div>
  <div class="sec" style="margin-top:14px">
    ${banner}
    <div class="card">
      <div class="money"><span><b>${rupee(g.collected)}</b> collected</span><span>of <b>${rupee(g.total)}</b></span></div>
      <div class="bar"><div style="width:${pct}%"></div></div>
      <div class="money"><span>${paidCount} of ${g.maxPlayers} paid · min ${g.minPlayers}</span><span>${rupee(g.shareAmount)} each</span></div>
    </div>
    ${g.status === 'HELD' || g.status === 'CONFIRMED' ? `
    <div class="card">
      <div class="info" style="margin-bottom:8px">Invite your friends with this code</div>
      <div class="code"><span class="c">${esc(g.inviteCode)}</span><button class="btn small" id="share">Share</button></div>
    </div>` : ''}
    <div class="card">
      <h3 style="margin:0 0 4px;font-size:15px">Players (${active.length}/${g.maxPlayers})</h3>
      ${g.players.map(p => `<div class="player">${avatar(p.name, p.userId)}<div class="nm">${esc(p.name)}${p.userId === me().id ? ' (you)' : ''}<small>${p.captain ? '👑 Captain · ' : ''}${rupee(p.shareAmount)}</small></div>
        <span class="st ${p.status}">${({ PAID: 'Paid', JOINED: 'Not paid', DROP_REQUESTED: 'Leaving', DROPPED: 'Left', OFFER_EXPIRED: 'Missed' })[p.status] || p.status}</span></div>`).join('')}
      ${g.status === 'HELD' ? [...Array(Math.min(empty, 4))].map(() => `<div class="player"><div class="av empty">+</div><div class="nm" style="color:#b8bec7;font-weight:400">Open spot</div></div>`).join('') : ''}
      ${g.status === 'HELD' && empty > 4 ? `<div class="info">+ ${empty - 4} more open spots</div>` : ''}
    </div>
    <div id="actions"></div>
  </div>`;

  // actions
  const a = [];
  const canPay = (g.status === 'HELD' && g.myStatus === 'JOINED') || (g.status === 'CONFIRMED' && g.myStatus === 'JOINED');
  if (canPay && (swapOffer || Number(g.remaining) > 0)) a.push(`<button class="btn" id="pay">Pay my share · ${rupee(myShare)}</button>`);
  if (g.iAmCaptain && g.status === 'HELD' && Number(g.remaining) > 0 && paidCount >= g.minPlayers)
    a.push(`<button class="btn ghost" id="cover">Pay the rest myself · ${rupee(g.remaining)}</button>`);
  if (g.iAmCaptain && g.status === 'HELD' && paidCount < g.minPlayers && iPaid)
    a.push(`<div class="info center">Once ${g.minPlayers} players have paid, you can cover the rest.</div>`);
  if (!g.iAmCaptain && ['HELD', 'CONFIRMED'].includes(g.status) && ['JOINED', 'PAID'].includes(g.myStatus))
    a.push(`<button class="btn danger" id="leave">${g.status === 'CONFIRMED' && iPaid ? "Can't make it? Find a replacement" : 'Leave this game'}</button>`);
  if (g.iAmCaptain && ['HELD', 'CONFIRMED'].includes(g.status))
    a.push(`<button class="btn danger" id="cancel">Cancel booking</button>`);
  $('#actions').innerHTML = a.join('<div style="height:8px"></div>');

  $('#share') && ($('#share').onclick = () => {
    const text = `Football at ${g.turfName}, ${fmtDate(g.date)} ${fmtTime(g.startTime)}. ${rupee(g.shareAmount)} each. Join on TurfSlot with code ${g.inviteCode}`;
    navigator.clipboard?.writeText(text).then(() => toast('Invite copied. Paste it in your WhatsApp group!', 'ok'), () => toast(text));
  });
  $('#pay') && ($('#pay').onclick = () => paySheet(g, 'pay', myShare));
  $('#cover') && ($('#cover').onclick = () => paySheet(g, 'cover', Number(g.remaining)));
  $('#leave') && ($('#leave').onclick = () => confirmSheet(
    g.status === 'CONFIRMED' && iPaid ? 'Find a replacement?' : 'Leave this game?',
    g.status === 'CONFIRMED' && iPaid
      ? 'The game is already paid for, so you can only leave if someone from the waitlist takes your spot. They get 10 minutes to pay; once they do, you get your money back.'
      : iPaid ? 'You will be refunded and the next person on the waitlist gets your spot.' : 'Your spot opens up for someone else.',
    'Yes, leave', async () => { const r = await api('POST', `/api/bookings/${g.bookingId}/leave`); toast(r.message, 'ok'); }));
  $('#cancel') && ($('#cancel').onclick = () => confirmSheet('Cancel this booking?',
    `Everyone who paid gets <b>${refundPct}%</b> back${g.status === 'CONFIRMED' ? ` (game is ${hoursLeft >= 24 ? 'more than 24h' : hoursLeft >= 6 ? '6–24h' : 'less than 6h'} away)` : ''}. The slot is released.<div class="summary"><div><span>24h+ before</span><span>100%</span></div><div><span>6–24h before</span><span>50%</span></div><div><span>Under 6h</span><span>0%</span></div></div>`,
    'Cancel booking', async () => { const r = await api('POST', `/api/bookings/${g.bookingId}/cancel`); toast(`Cancelled. ${Number(r.refundFraction) * 100}% refund on its way.`, 'ok'); }));

  // countdown
  clearInterval(state.tickTimer);
  if (g.status === 'HELD' && g.holdExpiresAt) {
    const tick = () => {
      const s = Math.max(0, Math.floor((new Date(g.holdExpiresAt) - Date.now()) / 1000));
      const t = $('#timer'); if (t) t.textContent = `${String(Math.floor(s / 60)).padStart(2, '0')}:${String(s % 60).padStart(2, '0')}`;
    };
    tick(); state.tickTimer = setInterval(tick, 1000);
  }
}

function confirmSheet(title, body, okText, action) {
  sheet(`<h2>${title}</h2><div class="info" style="margin:8px 0 16px">${body}</div>
    <div class="row"><button class="btn ghost" id="no">Go back</button><button class="btn" style="background:var(--red)" id="yes">${okText}</button></div>`);
  $('#no').onclick = closeSheet;
  $('#yes').onclick = async () => {
    $('#yes').disabled = true;
    try { await action(); closeSheet(); render(); } catch (err) { toast(err.message, 'bad'); closeSheet(); render(); }
  };
}

// ---------- payment ----------
function paySheet(g, kind, amount) {
  const apps = [['GPay', '#4285f4', 'G'], ['PhonePe', '#5f259f', 'Pe'], ['Paytm', '#00baf2', 'P'], ['Card', '#17202b', '💳']];
  let pick = 0;
  // One key per checkout. Retries / double taps reuse it, so the server charges at most once.
  const idemKey = crypto.randomUUID();
  const draw = () => {
    sheet(`<h2>Pay ${rupee(amount)}</h2>
      <div class="info" style="margin-bottom:12px">${kind === 'cover' ? 'Covering the remaining amount' : 'Your share'} for ${esc(g.turfName)}, ${fmtDate(g.date)} ${fmtTime(g.startTime)}</div>
      ${apps.map((x, i) => `<div class="upi ${i === pick ? 'on' : ''}" data-i="${i}"><div class="ic" style="background:${x[1]}">${x[2]}</div><div style="flex:1;font-weight:600">${x[0]}</div>${i === pick ? '✔️' : ''}</div>`).join('')}
      <div class="info" style="margin:6px 0 12px">🔒 Test mode: no real money moves.</div>
      <button class="btn" id="go">Pay ${rupee(amount)}</button>`);
    $('#sheet').querySelectorAll('.upi').forEach(el => el.onclick = () => { pick = Number(el.dataset.i); draw(); });
    $('#go').onclick = submit;
  };
  const submit = async () => {
    sheet(`<div class="center"><div class="spinner"></div><b>Processing payment…</b><div class="info">Waiting for ${apps[pick][0]}</div></div>`);
    $('#sheet-bg').onclick = null;
    try {
      const [p] = await Promise.all([
        api('POST', `/api/bookings/${g.bookingId}/${kind}`, null, { 'Idempotency-Key': idemKey }),
        new Promise(r => setTimeout(r, 1200))]);
      $('#sheet-bg').onclick = closeSheet;
      if (p.status === 'SUCCESS') {
        sheet(`<div class="center"><div class="big-ok">✓</div><h2>${rupee(p.amount)} paid</h2>
          <div class="info">Ref ${esc(p.gatewayRef || '')}<br>Payment #${p.id}</div><div style="height:16px"></div><button class="btn" id="done">Done</button></div>`);
        $('#done').onclick = () => { closeSheet(); render(); };
      } else if (p.status === 'PENDING') {
        sheet(`<div class="center"><div style="font-size:44px;margin-top:14px">⏳</div><h2>Payment pending</h2><div class="info">We couldn't confirm it with the bank yet. Don't pay again; we'll update it automatically within a few minutes.</div><div style="height:16px"></div><button class="btn" id="done">OK</button></div>`);
        $('#done').onclick = () => { closeSheet(); render(); };
      } else if (p.status === 'REFUND_PENDING') {
        sheet(`<div class="center"><div style="font-size:44px;margin-top:14px">↩️</div><h2>Too late</h2><div class="info">The booking ended before your payment went through, so it's being refunded.</div><div style="height:16px"></div><button class="btn" id="done">OK</button></div>`);
        $('#done').onclick = () => { closeSheet(); render(); };
      } else {
        sheet(`<div class="center"><div style="font-size:44px;margin-top:14px">❌</div><h2>Payment failed</h2><div class="info">${esc(p.failureReason || 'Declined')}</div><div style="height:16px"></div><button class="btn" id="done">Try again</button></div>`);
        $('#done').onclick = () => paySheet(g, kind, amount);
      }
    } catch (err) {
      $('#sheet-bg').onclick = closeSheet; closeSheet();
      toast(err.status === 429 ? 'Too many payment attempts. Wait a minute.' : err.message, 'bad'); render();
    }
  };
  draw();
}

// ---------- my games ----------
async function gamesScreen() {
  screen.innerHTML = `<div class="top"><h1>My games</h1><div class="sub">Games you're captain of or playing in</div></div><div class="sec" id="gl"><div class="skel"></div><div class="skel"></div></div>`;
  try {
    const games = await api('GET', '/api/games/mine');
    const upcoming = games.filter(g => ['HELD', 'CONFIRMED'].includes(g.status));
    const past = games.filter(g => !['HELD', 'CONFIRMED'].includes(g.status));
    const row = g => `<div class="game" data-id="${g.bookingId}" style="cursor:pointer">
      <div class="d">${new Date(g.date + 'T00:00').toLocaleDateString('en-IN', { month: 'short' })}<b>${Number(g.date.slice(8))}</b></div>
      <div class="i"><div class="n">${esc(g.turfName)}</div><div class="m">${fmtTime(g.startTime)} · ${g.players.filter(p => p.status === 'PAID').length}/${g.maxPlayers} paid${g.iAmCaptain ? ' · 👑 Captain' : ''}</div></div>
      <span class="pill ${g.status}">${g.status}</span></div>`;
    $('#gl').innerHTML = (upcoming.length ? '<h3>Upcoming</h3>' + upcoming.map(row).join('') : `<div class="card center"><div style="font-size:40px">🏟️</div><b>No games yet</b><div class="info">Book a slot or join with an invite code.</div><div style="height:10px"></div><button class="btn" onclick="go('home')">Find a turf</button></div>`)
      + (past.length ? '<h3 style="margin-top:18px">Past & cancelled</h3>' + past.map(row).join('') : '');
    screen.querySelectorAll('.game').forEach(r => r.onclick = () => go('game/' + r.dataset.id));
  } catch (err) { toast(err.message, 'bad'); }
}

// ---------- profile ----------
function profileScreen() {
  const u = me();
  screen.innerHTML = `<div class="top"><h1>Profile</h1></div>
  <div class="sec"><div class="card" style="display:flex;gap:12px;align-items:center">${avatar(u.name, u.id)}<div><b>${esc(u.name)}</b><div class="info">+91 ${esc(u.phone)} · ${esc(u.role)}</div></div></div>
  <div class="card info"><b>How TurfSlot works</b><br>1. Pick a slot and hold it for 15 minutes.<br>2. Share the invite code with your team.<br>3. Everyone pays their own share.<br>4. Fully paid = confirmed. Not paid in time = released and refunded.</div>
  <button class="btn danger" id="lo">Log out</button></div>`;
  $('#lo').onclick = logout;
}

// invite links: /#join/CODE
if (location.hash.startsWith('#join/')) {
  const code = location.hash.slice(6).toUpperCase();
  if (me()) { location.hash = 'home'; joinWithCode(code); } else { sessionStorage.setItem('pendingInvite', code); location.hash = ''; }
}
render();
