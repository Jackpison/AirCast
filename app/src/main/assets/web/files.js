"use strict";
const input = document.getElementById("file");
const send = document.getElementById("send");
const result = document.getElementById("result");
send.addEventListener("click", async () => {
  if (!input.files.length) { result.textContent = "Choose a file first."; return; }
  send.disabled = true;
  const lines = [];
  for (const file of input.files) {
    if (file.size > 5e6) { lines.push(`${file.name}: too large for a subtitle file`); continue; }
    try {
      const r = await fetch("/subtitles", { method: "POST", body: file, headers: { "X-Code": send.dataset.code, "X-Name": encodeURIComponent(file.name) } });
      lines.push(`${file.name}: ${await r.text()}`);
    } catch { lines.push(`${file.name}: the TV did not answer`); }
  }
  result.textContent = lines.join(". ");
  send.disabled = false;
});
