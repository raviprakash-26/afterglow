// Touch-friendly pull-to-refresh for the app's scrollable content pane.
export function bindPullToRefresh({ element, indicator, label, onRefresh, threshold = 68 }) {
  let startY = null;
  let distance = 0;
  let refreshing = false;

  const render = (amount) => {
    const visible = Math.min(1, amount / 28);
    const offset = Math.min(112, amount) - 44;
    indicator.style.transform = `translate(-50%, ${offset}px)`;
    indicator.style.opacity = String(visible);
    indicator.setAttribute('aria-hidden', 'false');
    label.textContent = amount >= threshold ? 'Release to refresh' : 'Pull down to refresh';
  };

  const reset = () => {
    startY = null;
    distance = 0;
    indicator.classList.remove('pull-dragging', 'pull-refreshing');
    indicator.style.transform = '';
    indicator.style.opacity = '';
    indicator.setAttribute('aria-hidden', 'true');
    label.textContent = 'Pull down to refresh';
  };

  const start = (event) => {
    if (refreshing || event.touches?.length !== 1 || element.scrollTop > 0) return;
    if (event.target?.closest?.('button, a, input, textarea, select, [contenteditable="true"]')) return;
    startY = event.touches[0].clientY;
    distance = 0;
  };

  const move = (event) => {
    if (startY === null || refreshing || event.touches?.length !== 1) return;
    const delta = event.touches[0].clientY - startY;
    if (delta <= 0 || element.scrollTop > 0) {
      reset();
      return;
    }
    if (delta < 7) return;
    event.preventDefault();
    distance = Math.min(112, delta * 0.55);
    indicator.classList.add('pull-dragging');
    render(distance);
  };

  const end = () => {
    if (startY === null) return;
    startY = null;
    if (distance < threshold) {
      reset();
      return;
    }
    refreshing = true;
    indicator.classList.remove('pull-dragging');
    indicator.classList.add('pull-refreshing');
    indicator.style.transform = 'translate(-50%, 12px)';
    indicator.style.opacity = '1';
    indicator.setAttribute('aria-hidden', 'false');
    label.textContent = 'Refreshing Sonora…';
    Promise.resolve().then(onRefresh).catch(() => {
      refreshing = false;
      reset();
    });
  };

  element.addEventListener('touchstart', start, { passive: true });
  element.addEventListener('touchmove', move, { passive: false });
  element.addEventListener('touchend', end, { passive: true });
  element.addEventListener('touchcancel', reset, { passive: true });

  return () => {
    element.removeEventListener('touchstart', start);
    element.removeEventListener('touchmove', move);
    element.removeEventListener('touchend', end);
    element.removeEventListener('touchcancel', reset);
  };
}
