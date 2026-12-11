package org.myloganalyzer;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.mock.web.MockHttpSession;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("demo")
class DemoConsoleTest {
    @Autowired MockMvc mvc;

    @Test void rendersUnderConfiguredWarContext() throws Exception {
        mvc.perform(get("/mla/console/logs").contextPath("/mla"))
            .andExpect(status().isOk())
            .andExpect(content().string(containsString("/mla/css/console.css")));
    }

    @Test void rejectsUnknownNavigationRoute() throws Exception {
        mvc.perform(get("/console/unknown")).andExpect(status().isNotFound());
    }

    @Test void rendersAnIndependentPageAtEveryMenuDepth() throws Exception {
        String[] paths = {"/collection", "/collection/targets", "/collection/targets/infrastructure"};
        String[] titles = {"Collection", "Targets", "Infrastructure"};
        for (int i = 0; i < paths.length; i++) {
            mvc.perform(get("/mla/console" + paths[i]).contextPath("/mla"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("<h1>" + titles[i] + "</h1>")))
                .andExpect(content().string(containsString("class=\"section-label\" href=\"/mla/console/collection\"")))
                .andExpect(content().string(containsString("href=\"/mla/console/collection/targets/infrastructure\"")));
        }
    }

    @Test void keepsHostTabsLocalAndRejectsUnknownChildren() throws Exception {
        mvc.perform(get("/console/collection/targets/infrastructure"))
            .andExpect(status().isOk())
            .andExpect(content().string(containsString("href=\"#view-topology\">Topology</a>")))
            .andExpect(content().string(containsString("href=\"#view-infra-objects\">Infra objects</a>")));
        mvc.perform(get("/console/collection/targets/missing")).andExpect(status().isNotFound());
    }

    @Test void exposesSeparateControlsForBranchNavigationAndExpansion() throws Exception {
        mvc.perform(get("/console/collection/targets"))
            .andExpect(status().isOk())
            .andExpect(content().string(containsString("href=\"#view-log-assets\">Log assets</a>")))
            .andExpect(content().string(containsString("href=\"/console/collection/targets\"")))
            .andExpect(content().string(containsString("aria-controls=\"tree-collection-targets\"")))
            .andExpect(content().string(containsString("id=\"tree-collection-targets\"")))
            .andExpect(content().string(containsString("aria-label=\"Toggle Targets submenus\"")));
    }

    @Test void keepsBundledDummyRowsOutOfLiveMode() throws Exception {
        mvc.perform(get("/")).andExpect(status().isOk())
            .andExpect(content().string(containsString("1,920")))
            .andExpect(content().string(containsString("aria-checked=\"true\"")));
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("mla.dummy", false);
        mvc.perform(get("/").session(session)).andExpect(status().isOk())
            .andExpect(content().string(containsString("aria-checked=\"false\"")))
            .andExpect(content().string(org.hamcrest.Matchers.not(containsString("1,920"))));
    }

    @Test void returnsDemoHealthWithoutDatabase() throws Exception {
        mvc.perform(get("/healthz")).andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test void visualAnalysisHonorsDataModeAndValidatesWindow() throws Exception {
        mvc.perform(get("/ops/visual-summary").param("kind", "heatmap"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.heatmap.buckets.length()").value(24))
            .andExpect(jsonPath("$.counted").value(1920));
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("mla.dummy", false);
        mvc.perform(get("/ops/visual-summary").param("kind", "sources").session(session))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.counted").value(0));
        mvc.perform(get("/ops/visual-summary").param("kind", "heatmap").param("hours", "12"))
            .andExpect(status().isBadRequest());
    }

    @Test void rendersDistinctOperationalPages() throws Exception {
        mvc.perform(get("/console/logs/search")).andExpect(status().isOk())
            .andExpect(content().string(containsString("상세검색")))
            .andExpect(content().string(containsString("라이브 검색")));
        mvc.perform(get("/console/analytics/tools")).andExpect(status().isOk())
            .andExpect(content().string(containsString("심각도 프로파일")));
        mvc.perform(get("/console/analytics/heatmap")).andExpect(status().isOk())
            .andExpect(content().string(containsString("/js/visual-analysis.js")));
        mvc.perform(get("/console/analytics/source-profile")).andExpect(status().isOk())
            .andExpect(content().string(containsString("<h1>Source profile</h1>")));
        mvc.perform(get("/console/reports")).andExpect(status().isOk())
            .andExpect(content().string(containsString("보고서 비교")));
        MockHttpSession liveOnly = new MockHttpSession();
        liveOnly.setAttribute("mla.dummy", false);
        mvc.perform(get("/console/reports/evaluation").session(liveOnly)).andExpect(status().isOk())
            .andExpect(content().string(containsString("합성 1000건")));
    }
}
