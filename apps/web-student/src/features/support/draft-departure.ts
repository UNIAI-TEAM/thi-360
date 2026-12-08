// The workspace can unmount its editor on visibilitychange, before pagehide commits a navigation.
export function confirmDraftDeparture(destination: URL, discard: () => void) {
  const start = location.href;
  const controller = new AbortController();
  const { signal } = controller;
  function finish() {
    if (signal.aborted) return;
    controller.abort();
    discard();
  }
  function cancel() { controller.abort(); }
  window.addEventListener("pagehide", finish, { signal });
  // A fresh interaction in the original document supersedes the accepted link.
  for (const event of ["click", "keydown", "input"]) window.addEventListener(event, cancel, { capture: true, signal });
  return {
    signal,
    cancel,
    editorUnmounted() {
      if (location.href === destination.href) finish();
      else if (location.href !== start) cancel();
    },
  };
}
