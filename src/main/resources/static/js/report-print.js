// Printable report page (templates/report-detail.html): no inline handlers, so the page works under a strict CSP.
for (const button of document.querySelectorAll("[data-print]")) button.addEventListener("click", () => window.print());
for (const details of document.querySelectorAll(".report-table-wrap")) {
  // Always print the full interval table even if the reader collapsed it on screen.
  window.addEventListener("beforeprint", () => { details.dataset.wasOpen = String(details.open); details.open = true; });
  window.addEventListener("afterprint", () => { details.open = details.dataset.wasOpen === "true"; });
}
