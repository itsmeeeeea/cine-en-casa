// Cola de torrents para KITTV. Si la tele no contesta, se guardan y se vuelve a probar cada minuto.
const MAX = 10_000_000
const leer = () => chrome.storage.local.get({ codigo: '', activa: true, cola: [], ultimo: '' })

/** «192.168.1.40/12345678» → dirección y clave. */
function tele(codigo) {
  const m = /^(?:http:\/\/)?(\d{1,3}(?:\.\d{1,3}){3})(?::(\d+))?\/(\d{8})$/.exec(codigo.trim())
  return m && { url: `http://${m[1]}:${m[2] || 8081}`, clave: m[3] }
}

// Los cambios de la cola van de uno en uno: pueden llegar varias descargas a la vez.
let turno = Promise.resolve()
const enOrden = f => (turno = turno.then(f, f))

function avisar(texto) {
  chrome.notifications.create({ type: 'basic', iconUrl: 'icono.png', title: 'KITTV', message: texto.slice(0, 300) })
  return chrome.storage.local.set({ ultimo: texto })
}

async function pintar() {
  const { cola } = await leer()
  await chrome.action.setBadgeText({ text: cola.length ? String(cola.length) : '' })
  await chrome.action.setBadgeBackgroundColor({ color: '#e50914' })
  if (cola.length) await chrome.alarms.create('cola', { periodInMinutes: 1 })
  else await chrome.alarms.clear('cola')
}

const aTexto = b => { let s = ''; for (let i = 0; i < b.length; i += 8192) s += String.fromCharCode(...b.subarray(i, i + 8192)); return btoa(s) }
const aBytes = t => Uint8Array.from(atob(t), c => c.charCodeAt(0))

const guardar = e => enOrden(async () => {
  const { cola } = await leer()
  if (!cola.some(x => x.dato === e.dato)) await chrome.storage.local.set({ cola: [...cola, e] })
}).then(vaciar)

/** Pide a KITTV; null si la tele no contesta. */
async function pedir(t, ruta, cuerpo) {
  try {
    const r = await fetch(t.url + ruta, { method: 'POST', headers: { 'X-KITTV': t.clave }, body: cuerpo, signal: AbortSignal.timeout(20_000) })
    return { ok: r.ok, codigo: r.status, texto: await r.text() }
  } catch { return null }
}

const vaciar = () => enOrden(async () => {
  const { codigo, cola } = await leer()
  const t = tele(codigo)
  const quedan = [...cola]
  let espera = false
  while (t && quedan.length) {
    const e = quedan[0]
    const r = await pedir(t, '/add', e.tipo === 'magnet' ? e.dato : aBytes(e.dato))
    if (!r) { espera = true; break }
    if (r.codigo === 403) { await avisar('El código de KITTV ha cambiado. Cópialo otra vez de la página de Torrents.'); break }
    quedan.shift()
    await chrome.storage.local.set({ cola: quedan })
    await avisar(r.ok ? r.texto : `${e.nombre}: ${r.texto}`)
  }
  if (espera && cola.some(e => !e.avisado)) {
    await chrome.storage.local.set({ cola: quedan.map(e => ({ ...e, avisado: true })) })
    await avisar('KITTV no contesta. Lo mandaré solo en cuanto lo abras en la tele.')
  }
  await pintar()
})

const esTorrent = d => /\.torrent$/i.test(d.filename || '') || /bittorrent/i.test(d.mime || '')

chrome.downloads.onChanged.addListener(async c => {
  if (c.state?.current !== 'complete') return
  const [d] = await chrome.downloads.search({ id: c.id })
  if (!d || !esTorrent(d)) return
  const { codigo, activa } = await leer()
  if (!activa || !tele(codigo)) return
  const nombre = (d.filename || 'Torrent').split(/[\\/]/).pop()
  try {
    // Una extensión no puede leer la carpeta de descargas: se pide el archivo otra vez a la misma dirección.
    const r = await fetch(d.finalUrl || d.url, { credentials: 'include' })
    const b = new Uint8Array(await r.arrayBuffer())
    if (!r.ok || b[0] !== 100 || b.length > MAX) throw 0
    await guardar({ tipo: 'archivo', nombre, dato: aTexto(b) })
  } catch { await avisar(`No he podido mandar «${nombre}». Está en tus descargas: arrástralo a la página de Torrents de KITTV.`) }
})

/** El mensaje viene de la ventana de la extensión, no de una web. */
const propia = q => !!q.url?.startsWith(chrome.runtime.getURL(''))

chrome.runtime.onMessage.addListener((m, quien, responder) => {
  if (m.magnet) {
    const n = /[?&]dn=([^&]*)/.exec(m.magnet)
    let nombre = 'Enlace magnet'
    try { if (n) nombre = decodeURIComponent(n[1].replace(/\+/g, ' ')) } catch {}
    guardar({ tipo: 'magnet', nombre, dato: m.magnet })
  } else if (m.probar && propia(quien)) {
    const t = tele(m.probar)
    if (!t) { responder({ ok: false, texto: 'Ese código no es válido. Es algo como 192.168.1.40/12345678.' }); return }
    pedir(t, '/ping', '').then(r => {
      if (r?.ok) vaciar()
      responder(!r ? { ok: false, texto: 'KITTV no contesta. Ábrelo en la tele y comprueba que el ordenador está en la misma red.' }
        : { ok: r.ok, texto: r.ok ? 'Conectado con KITTV.' : r.texto })
    })
    return true
  } else if (m.vaciar && propia(quien)) enOrden(() => chrome.storage.local.set({ cola: [] })).then(pintar)
})

chrome.alarms.onAlarm.addListener(vaciar)
chrome.runtime.onStartup.addListener(vaciar)
chrome.runtime.onInstalled.addListener(pintar)
