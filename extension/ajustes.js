const $ = i => document.getElementById(i)
async function pintar() {
  const c = await chrome.storage.local.get({ codigo: '', activa: true, cola: [], ultimo: '' })
  if (document.activeElement !== $('codigo') && !$('codigo').value) $('codigo').value = c.codigo
  $('activa').checked = c.activa
  $('cola').textContent = c.cola.length ? `Pendientes de mandar: ${c.cola.length}` : ''
  $('vaciar').hidden = !c.cola.length
  $('ultimo').textContent = c.ultimo && `Último aviso: ${c.ultimo}`
}
$('ok').onclick = async () => {
  const codigo = $('codigo').value.trim()
  $('r').textContent = 'Probando…'
  await chrome.storage.local.set({ codigo })
  $('r').textContent = (await chrome.runtime.sendMessage({ probar: codigo })).texto
}
$('activa').onchange = () => chrome.storage.local.set({ activa: $('activa').checked })
$('vaciar').onclick = () => chrome.runtime.sendMessage({ vaciar: true })
chrome.storage.onChanged.addListener(pintar)
pintar()
