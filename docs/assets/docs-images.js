(function () {
  var script = document.currentScript;
  var src = (script && script.getAttribute("src")) || "";
  var imagesRoot = src.replace(/assets\/docs-images\.js(?:\?.*)?$/, "images/");
  if (!imagesRoot || imagesRoot === src) imagesRoot = "images/";

  function sharedName(raw) {
    if (!raw || /^(https?:|data:|\/\/)/i.test(raw)) return "";
    var clean = raw.split("#")[0].split("?")[0];
    var name = clean.split("/").pop();
    if (!/^(aiv-|fig-)[A-Za-z0-9._-]+\.(svg|png|jpg|jpeg|webp)$/i.test(name)) return "";
    if (clean.indexOf("airflow-benchmark") !== -1) return "";
    return name;
  }

  function fix(img) {
    var name = sharedName(img.getAttribute("src") || "");
    if (!name) return;
    var next = imagesRoot + name;
    if (img.getAttribute("src") !== next) img.setAttribute("src", next);
  }

  function run() {
    var imgs = document.querySelectorAll("img[src]");
    for (var i = 0; i < imgs.length; i++) fix(imgs[i]);
  }

  if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", run);
  else run();
})();
