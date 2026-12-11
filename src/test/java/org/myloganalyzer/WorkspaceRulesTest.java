package org.myloganalyzer;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WorkspaceRulesTest {
    @Test void weekStartsMondayInSeoul() {
        var range = ReportPeriod.WEEKLY.calendar(LocalDate.of(2026,12,11));
        assertEquals(Instant.parse("2026-12-06T15:00:00Z"),range.from());
        assertEquals(Instant.parse("2026-12-13T15:00:00Z"),range.to());
    }

    @Test void reportTrendSplitsAtKoreanCalendarBoundaries() {
        Instant start = Instant.parse("2026-12-10T14:30:00Z");
        Instant end = Instant.parse("2026-12-11T15:15:00Z");
        var buckets = WorkspaceReports.slices(start, end, "DAY");
        assertEquals(3, buckets.size());
        assertArrayEquals(new Instant[]{start, Instant.parse("2026-12-10T15:00:00Z")}, buckets.getFirst());
        assertArrayEquals(new Instant[]{Instant.parse("2026-12-11T15:00:00Z"), end}, buckets.getLast());
    }

    @Test void burstsReportTheSourceAndEvidence() {
        UUID target=UUID.randomUUID();
        Instant now=Instant.parse("2026-12-11T03:00:00Z");
        var rows=new ArrayList<WorkspaceData.Event>();
        for(int i=0;i<14;i++) rows.add(new WorkspaceData.Event(i,target,"access","fixture",now,now,"ERROR","timeout 75",true));
        var result=WorkspaceAnalysis.analyze(rows,"BURST");
        assertEquals(14,result.count());
        assertEquals("access",result.alerts().getFirst().source());
        assertEquals("CRITICAL",result.alerts().getFirst().priority());
        assertEquals("timeout 75",result.alerts().getFirst().evidence());
    }
}
