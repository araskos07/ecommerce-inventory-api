// Applies the saved theme before anything paints, so there is no flash of the wrong colours
(function () {
  var t = null;
  try { t = localStorage.getItem('depotly.theme'); } catch (e) { }
  document.documentElement.dataset.theme = t === 'dark' ? 'dark' : 'light';
})();
