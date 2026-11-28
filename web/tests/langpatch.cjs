// The app starts in Hebrew whatever the browser says (as the Android app does), until English is picked.
// A test that opens the page with an English browser (locale 'en-US') and reads English text requires this
// file after 'playwright': a context gets the language its locale names, stored as the setting is.
const { chromium } = require('playwright')
if (!chromium.__langPatched) {
  const launch = chromium.launch.bind(chromium)
  const apply = async (ctx, locale) => {
    const l = String(locale ?? 'en-US').startsWith('he') ? 'he' : 'en'
    await ctx.addInitScript((l) => {
      try { for (const k of ['onit.lang', 'onit-beta.lang']) if (!localStorage.getItem(k)) localStorage.setItem(k, l) } catch {}
    }, l)
  }
  chromium.launch = async (...a) => {
    const b = await launch(...a)
    const nc = b.newContext.bind(b)
    const np = b.newPage.bind(b)
    b.newContext = async (o = {}) => { const c = await nc(o); await apply(c, o.locale); return c }
    b.newPage = async (o = {}) => { const p = await np(o); await apply(p.context(), o.locale); return p }
    return b
  }
  chromium.__langPatched = true
}
