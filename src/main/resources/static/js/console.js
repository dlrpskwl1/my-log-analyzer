const root = document.documentElement;
const theme = document.querySelector("#theme");
const sidebar = document.querySelector("#sidebar");
const navigation = document.querySelector("#navigation");
const toggle = document.querySelector("#toggle");
const tabs = [...document.querySelectorAll(".tabs a")];
const page = document.body.dataset.page;

function setTheme(dark) {
  root.dataset.theme = dark ? "dark" : "light";
  theme.textContent = dark ? "Light theme" : "Dark theme";
  theme.setAttribute("aria-pressed", String(dark));
  localStorage.setItem("mla.theme", root.dataset.theme);
}

function setSidebar(collapsed) {
  sidebar.classList.toggle("collapsed", collapsed);
  navigation.hidden = collapsed;
  toggle.setAttribute("aria-expanded", String(!collapsed));
  localStorage.setItem("mla.sidebar", String(collapsed));
}

function showView() {
  const requested = location.hash || localStorage.getItem("mla.view." + page);
  const current = tabs.find(tab => tab.hash === requested) || tabs[0];
  tabs.forEach(tab => {
    const selected = tab === current;
    document.getElementById(tab.hash.slice(1)).hidden = !selected;
    if (selected) tab.setAttribute("aria-current", "location");
    else tab.removeAttribute("aria-current");
  });
  localStorage.setItem("mla.view." + page, current.hash);
}

setTheme(localStorage.getItem("mla.theme") === "dark");
setSidebar(localStorage.getItem("mla.sidebar") === "true");
document.querySelectorAll(".branch-toggle").forEach(button => {
  const branchId = button.getAttribute("aria-controls");
  const branch = document.getElementById(branchId);
  const key = "mla.branch." + branchId;
  const saved = localStorage.getItem(key);

  function setExpanded(expanded) {
    button.setAttribute("aria-expanded", String(expanded));
    branch.hidden = !expanded;
  }

  setExpanded(saved === null ? button.dataset.activeBranch === "true" : saved === "true");
  button.hidden = false;
  button.addEventListener("click", () => {
    const expanded = button.getAttribute("aria-expanded") !== "true";
    setExpanded(expanded);
    localStorage.setItem(key, String(expanded));
  });
});
showView();
theme.addEventListener("click", () => setTheme(root.dataset.theme !== "dark"));
toggle.addEventListener("click", () => setSidebar(!sidebar.classList.contains("collapsed")));
addEventListener("hashchange", showView);
for (const form of document.querySelectorAll("[data-archive-target]")) {
  form.addEventListener("submit", event => {
    if (!confirm("수집을 중단하고 활성 대상에서 삭제합니다. 기존 로그는 보존됩니다. 계속하시겠습니까?")) {
      event.preventDefault();
    }
  });
}
