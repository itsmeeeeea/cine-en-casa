// Al pulsar un enlace magnet, mandarlo a KITTV en vez de buscar un programa en el ordenador.
let listo = false
const leer = () => chrome.storage.local.get(['codigo', 'activa']).then(c => { listo = !!c.codigo && c.activa !== false })
leer()
chrome.storage.onChanged.addListener(leer)
document.addEventListener('click', e => {
  if (!listo || !e.isTrusted) return
  const a = e.composedPath().find(n => n.tagName === 'A' && typeof n.href === 'string')
  if (!a || !/^magnet:\?/i.test(a.href)) return
  e.preventDefault()
  chrome.runtime.sendMessage({ magnet: a.href })
}, true)
