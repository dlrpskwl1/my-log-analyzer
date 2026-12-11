package org.myloganalyzer;

import java.util.List;

record MenuPage(String path, String label, List<Tab> tabs, List<MenuPage> children) {
    public String treeId() {
        return "tree" + path.replace('/', '-');
    }

    static final List<MenuPage> SECTIONS = List.of(
        page("/overview", "Overview", "Dashboard", "Recent events"),
        page("/collection", "Collection", "Collection guide", "Connection status",
            page("/collection/targets", "Targets", "Devices", "Log assets",
                page("/collection/targets/infrastructure", "Infrastructure", "Topology", "Infra objects"))),
        page("/logs", "Logs", "Recent events", "Message patterns",
            page("/logs/search", "Search", "Advanced search", "Live search")),
        page("/analytics", "Analytics", "Anomalies", "Manual analysis",
            page("/analytics/tools", "Analysis tools", "Severity profile", "Burst comparison"),
            page("/analytics/heatmap", "Event heatmap", "Event heatmap", null),
            page("/analytics/source-profile", "Source profile", "Source profile", null)),
        page("/reports", "Reports", "Report center", "Comparison",
            page("/reports/evaluation", "Detection benchmark", "Evaluation", "Downloads"))
    );

    private static MenuPage page(String path, String label, String firstTab, String secondTab, MenuPage... children) {
        return new MenuPage(path, label,
            secondTab == null ? List.of(tab(firstTab)) : List.of(tab(firstTab), tab(secondTab)), List.of(children));
    }

    private static Tab tab(String label) {
        return new Tab(label.toLowerCase(java.util.Locale.ROOT).replace(' ', '-'), label);
    }

    record Tab(String id, String label) {}
}
