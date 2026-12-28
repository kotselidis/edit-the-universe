{ // as long as a page holds this line, the server stays
  const hold = () => { new WebSocket(`ws://${location.host}/here`).onclose = () => setTimeout(hold, 1000) }
  hold()
}

const $ = id => document.getElementById(id)
const sky = $('sky'), pen = sky.getContext('2d', { alpha: false }), code = $('law')
const calm = matchMedia('(prefers-reduced-motion: reduce)').matches
const mac = /Mac/.test(navigator.platform)
const look = { yaw: 0.6, pitch: 0.62, distance: 25, side: 0.14, camera: false }
const wanted = { ...look }
let socket, stars = 0, frames = 0, since = performance.now(), touched = -1e9, video = null

$('change').querySelector('kbd').textContent = mac ? '⌘ Enter' : 'Ctrl Enter'

function connect() {
  socket = new WebSocket(`ws://${location.host}/sky`)
  socket.binaryType = 'arraybuffer'
  socket.onopen = () => ask()
  socket.onmessage = e => typeof e.data === 'string' ? hear(JSON.parse(e.data)) : arrive(e.data)
  socket.onclose = e => {
    done()
    if (e.code === 4000) { say('The universe moved to another tab. Reload this page to get it back.', true); return }
    say('Connection lost. Trying again.', true); started = false; setTimeout(connect, 2000)
  }
}

/** One picture is asked for at a time, so a slow computer shows fewer of them, not older ones. */
function ask() {
  if (socket.readyState !== WebSocket.OPEN) return
  const now = performance.now()
  if (!calm && now - touched > 4000) wanted.yaw += 0.0007
  for (const k of ['yaw', 'pitch', 'distance', 'side']) look[k] += (wanted[k] - look[k]) * 0.14
  look.camera = video !== null
  socket.send(JSON.stringify({ look }))
}

/** Shows a picture with the next refresh of the screen, and lets the server draw another one meanwhile. */
let next = null
function arrive(bytes) {
  const behind = next !== null // the last one is not on the screen yet, so there is no hurry; or nobody is looking
  next = bytes
  if (behind) return
  ask()
  requestAnimationFrame(() => { const late = next !== bytes; show(next); next = null; if (late) ask() })
}

function show(bytes) {
  pen.putImageData(new ImageData(new Uint8ClampedArray(bytes), sky.width, sky.height), 0, 0)
  frames++
  const now = performance.now()
  if (now - since > 1000) { $('count').textContent = `${stars.toLocaleString('en')} stars, ${Math.round(frames * 1000 / (now - since))} pictures a second`; frames = 0; since = now }
}

let started = false, second = false, doing = null, wishes = 'NONE', empty = false
function hear(news) {
  stars = news.stars
  const turned = news.wishes !== wishes
  if (turned) { wishes = news.wishes; lock() }
  if (news.piece != null) { // the language model writes
    if (doing !== 'wish') return
    if (empty) { code.value = ''; empty = false; say('Writing a law of physics') }
    code.value += news.piece; paint(); return
  }
  if (news.retry) { say(news.retry + '. Trying again.', true); empty = true; return }
  if (!news.ready) {
    if (news.problem) say('The universe did not start: ' + news.problem, true)
    else { say('Making stars'); setTimeout(ask, 300) }
    return
  }
  if (!started) { started = true; second = news.coming; news.coming = false; if (second) wanted.distance = 50; say('This Java method holds the galaxy together. Change it.'); lock() }
  if (turned && wishes === 'FAILED') say(`The model did not start: ${news.trouble}.`, true)
  const over = news.law || news.millis || news.broken || news.coming // or it only says how the language model is
  if (news.law && (!code.value || doing)) { code.value = news.law; paint() }
  if (!over) return
  if (news.broken === 'Stopped') say('Stopped. The old laws stay in force.')
  else if (news.broken) say(news.broken + '. The old laws stay in force.', true)
  else if (news.coming) { say('Another galaxy is falling towards this one. Nobody told the stars what to do.'); wanted.distance = Math.max(wanted.distance, 50); second = true }
  else if (news.millis && doing === 'wish') say(`Your wish is in force. It took ${Math.round(news.millis)} milliseconds to compile, and nothing was restarted.`)
  else if (news.millis) say(`In force after ${Math.round(news.millis)} milliseconds. Nothing was restarted.`)
  else if (doing === 'again') { say('Everything is as it was.'); wanted.distance = 25; second = false }
  done()
}

function done() { doing = null; empty = false; lock() }

/** What can be pressed right now. */
function lock() {
  for (const b of ['change', 'again']) $(b).disabled = doing !== null
  $('collide').disabled = doing !== null || second
  code.readOnly = doing === 'wish'
  $('models').hidden = !started || wishes === 'LOADING' || wishes === 'READY'
  $('wishes').hidden = !$('models').hidden || wishes === 'NONE'
  $('samples').hidden = wishes !== 'READY'
  for (const b of $('samples').children) b.disabled = doing !== null
  $('wish').disabled = wishes !== 'READY' || doing !== null
  $('wish').placeholder = wishes === 'LOADING' ? 'The language model is waking up' : 'Make a wish: tear the galaxy into rings'
  $('grant').disabled = doing === 'wish' ? false : wishes !== 'READY' || doing !== null
  $('grant').textContent = doing === 'wish' ? 'Stop' : 'Make it so'
}

function say(text, bad = false) { $('said').textContent = text; $('said').className = bad ? 'bad' : '' }

function send(wish) {
  if (doing || socket.readyState !== WebSocket.OPEN) return
  doing = Object.keys(wish)[0]; lock(); socket.send(JSON.stringify(wish))
}
$('wishes').onsubmit = e => {
  e.preventDefault()
  if (doing === 'wish') { socket.send(JSON.stringify({ stop: true })); return }
  const wish = $('wish').value.trim()
  if (!wish || wishes !== 'READY') return
  empty = true; send({ wish }); if (doing === 'wish') say('Reading your wish')
}
for (const wish of ['Make gravity beat like a heart', 'Tear the galaxy into rings', 'Put a huge black hole in the middle', 'Push everything apart', 'Turn gravity off far away from the middle']) {
  const b = document.createElement('button'); b.textContent = wish
  b.onclick = () => { $('wish').value = wish; $('wishes').requestSubmit() }
  $('samples').append(b)
}
$('model').value = localStorage.getItem('model') ?? ''
$('models').onsubmit = e => {
  e.preventDefault()
  const model = $('model').value.trim()
  if (!model || socket.readyState !== WebSocket.OPEN) return
  localStorage.setItem('model', model); say(''); socket.send(JSON.stringify({ model }))
}
const change = () => send({ law: code.value })
$('change').onclick = change
$('collide').onclick = () => send({ collide: true })
$('again').onclick = () => send({ again: true })

const KINDS = /(\/\*[\s\S]*?\*\/|\/\/[^\n]*)|\b(float|int|boolean|return|if|else)\b|(\b\d+\.?\d*f?\b)|(\b[a-zA-Z_]\w*(?=\s*\())/g
function paint() {
  const parts = []; let at = 0
  for (const m of code.value.matchAll(KINDS)) {
    parts.push(code.value.slice(at, m.index)); at = m.index + m[0].length
    const s = document.createElement('span'); s.className = m[1] ? 'c' : m[2] ? 'k' : m[3] ? 'n' : 'f'; s.textContent = m[0]; parts.push(s)
  }
  parts.push(code.value.slice(at) + '\n'); $('colors').replaceChildren(...parts)
}
code.addEventListener('input', paint)
addEventListener('keydown', e => {
  if ((e.metaKey || e.ctrlKey) && (e.key === 'Enter' || e.key === 's')) { e.preventDefault(); if (e.target === $('wish')) $('wishes').requestSubmit(); else change() }
  if (e.key === 'Escape') { if (document.body.classList.contains('bare')) $('hide').click(); else document.activeElement?.blur() }
})

$('hide').onclick = () => {
  const bare = document.body.classList.toggle('bare')
  $('hide').textContent = bare ? 'Show the code' : 'Hide the code'; wanted.side = bare ? 0 : 0.14
}

const fingers = new Map()
sky.addEventListener('pointerdown', e => { sky.setPointerCapture(e.pointerId); fingers.set(e.pointerId, e); document.activeElement?.blur() })
sky.addEventListener('pointermove', e => {
  const before = fingers.get(e.pointerId)
  if (!before) return
  touched = performance.now()
  if (fingers.size === 1) {
    wanted.yaw -= (e.clientX - before.clientX) * 0.005
    wanted.pitch = Math.max(-1.45, Math.min(1.45, wanted.pitch + (e.clientY - before.clientY) * 0.005))
  } else {
    const other = [...fingers.values()].find(f => f.pointerId !== e.pointerId), apart = f => Math.hypot(f.clientX - other.clientX, f.clientY - other.clientY)
    zoom(apart(before) / Math.max(1, apart(e)))
  }
  fingers.set(e.pointerId, e)
})
for (const kind of ['pointerup', 'pointercancel']) sky.addEventListener(kind, e => fingers.delete(e.pointerId))
const zoom = by => { wanted.distance = Math.max(6, Math.min(60, wanted.distance * by)); touched = performance.now() }
sky.addEventListener('wheel', e => { e.preventDefault(); zoom(Math.exp(Math.max(-60, Math.min(60, e.deltaY)) * 0.002)) }, { passive: false })

$('camera').onclick = async () => {
  if (video) {
    video.srcObject.getTracks().forEach(t => t.stop()); video = null
    $('camera').setAttribute('aria-pressed', 'false'); $('camera').textContent = 'Put me behind it'; return
  }
  try {
    const stream = await navigator.mediaDevices.getUserMedia({ video: { width: 1280, height: 720 } })
    const v = document.createElement('video'); v.srcObject = stream; v.muted = true; v.playsInline = true; await v.play()
    video = v; $('camera').setAttribute('aria-pressed', 'true'); $('camera').textContent = 'Camera off'
    film()
  } catch (e) { say(e.name === 'NotAllowedError' ? 'The browser may not use the camera.' : 'No camera found.', true) }
}
const small = new OffscreenCanvas(640, 360), smallPen = small.getContext('2d', { willReadFrequently: true })
function film() { // the pictures go to the Java process on this computer, and no further
  if (!video) return
  const w = video.videoWidth, h = video.videoHeight, wide = Math.min(w, h * 16 / 9), high = Math.min(h, w * 9 / 16)
  smallPen.drawImage(video, (w - wide) / 2, (h - high) / 2, wide, high, 0, 0, 640, 360)
  if (socket.readyState === WebSocket.OPEN && socket.bufferedAmount < 1e6) socket.send(smallPen.getImageData(0, 0, 640, 360).data)
  setTimeout(film, 33)
}

connect()
