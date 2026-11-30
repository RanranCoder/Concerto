package com.pams.module.schedule.python;

import com.pams.module.schedule.python.PythonSchedulingClient.Candidate;
import com.pams.module.schedule.python.PythonSchedulingClient.Planning;
import com.pams.module.schedule.python.PythonSchedulingClient.PlanningResult;
import com.pams.module.schedule.python.PythonSchedulingClient.Selection;
import com.pams.module.schedule.python.PythonSchedulingClient.Shift;
import com.pams.module.schedule.python.PythonSchedulingClient.Slot;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ScheduleSelectionTest {
    @Test
    void aWorkerCannotSelectUnknownUnavailableOrOverlappingPeople() {
        var people = List.of(new Candidate(0, true, "1-3 单"), new Candidate(1, true, "2-4 双"),
                new Candidate(2, false, null), new Candidate(3, true, "1-4"));
        String day = "2026-09-14";
        var input = new Planning(1, "input", "2026-09-07", 1, List.of(
                new Slot(day, 100, 200, people), new Slot(day, 150, 210, people),
                new Slot(day, 200, 300, people)), List.of(new Shift(day, 90L, 150L, false, List.of(3))));
        var forged = new Selection(List.of(999), List.of(), List.of(), false, 0, List.of());
        var result = ScheduleSelection.resolve(input, new PlanningResult(1, "input", List.of(forged, forged, forged)));

        assertThat(result).extracting(Selection::picked).containsExactly(List.of(1), List.of(), List.of(3));
        assertThat(result.get(0).unbound()).containsExactly(2);
        assertThat(result.get(0).conflicting()).containsExactly(3);
        assertThat(result.get(1).reasons()).contains("EXISTING_SHIFT");
    }
}
