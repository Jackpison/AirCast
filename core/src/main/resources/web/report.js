"use strict";
const report = document.getElementById("report");
const copy = document.getElementById("copy");
copy.hidden = false;
copy.addEventListener("click", () => {
  // The newer clipboard functions work on secure pages only.
  report.focus();
  report.setSelectionRange(0, report.value.length);
  let done = false;
  try { done = document.execCommand("copy"); } catch { /* the text stays selected */ }
  document.getElementById("result").textContent = done ? "Copied. Paste it into your message." : "The report is selected. Choose Copy in your browser.";
});
