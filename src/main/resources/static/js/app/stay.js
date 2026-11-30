// Whether the person is still where they were. Work that waits on the server takes a check before it sends its
// request; when the answer comes, the check tells whether it may still close the panel, draw the page again or take
// the person somewhere. Once they have moved on (a link, a shortcut, the back button), their new page is left alone.

// Counts navigations, so leaving a page and coming back to it before the answer arrives counts as moving on too
let navigations = 0;
window.addEventListener('hashchange', () => { navigations++; });

/** Notes where the person is now and returns a check that stays true until they navigate. */
export function stillHere() {
  const at = navigations;
  const hash = location.hash;
  return () => at === navigations && location.hash === hash;
}
