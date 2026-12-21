// A touch swipe on the page, from real touch events (the DevTools protocol), for the tests of swipe-to-dismiss and the task stack.
// swipe(page, selector, dx, dy): a finger put down at the middle of the element, moved by (dx, dy) in five steps, and lifted.
async function swipe(p, sel, dx, dy, o = {}) {
  const box = await p.locator(sel).first().boundingBox()
  if (!box) throw new Error('swipe: no box for ' + sel)
  const cdp = await p.context().newCDPSession(p)
  const x = box.x + box.width * (o.fx ?? 0.5), y = box.y + box.height / 2
  await cdp.send('Input.dispatchTouchEvent', { type: 'touchStart', touchPoints: [{ x, y }] })
  for (let k = 1; k <= 5; k++) await cdp.send('Input.dispatchTouchEvent', { type: 'touchMove', touchPoints: [{ x: x + (dx * k) / 5, y: y + (dy * k) / 5 }] })
  await cdp.send('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] })
  await cdp.detach()
  await p.waitForTimeout(o.wait ?? 350)
}
module.exports = { swipe }
