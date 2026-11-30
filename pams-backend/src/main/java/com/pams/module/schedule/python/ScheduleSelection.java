package com.pams.module.schedule.python;

import com.pams.common.BizException;
import com.pams.module.schedule.generator.WeekRangeParser;
import com.pams.module.schedule.python.PythonSchedulingClient.Planning;
import com.pams.module.schedule.python.PythonSchedulingClient.PlanningResult;
import com.pams.module.schedule.python.PythonSchedulingClient.Selection;
import com.pams.module.schedule.python.PythonSchedulingClient.Shift;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Checks every returned assignment and runs the local solver when the computation service is unavailable. */
public final class ScheduleSelection {
    private ScheduleSelection() {}

    public static List<Selection> resolve(Planning input, PlanningResult result) {
        if (result != null && result.schema_version() == input.schema_version()
                && input.input_version().equals(result.input_version()) && result.slots() != null
                && result.slots().size() == input.slots().size()) {
            var validated = evaluate(input, result.slots());
            if (validated != null) return validated;
        }
        return evaluate(input, null);
    }

    private static List<Selection> evaluate(Planning input, List<Selection> remote) {
        LocalDate semesterStart = input.semester_start() == null ? null : LocalDate.parse(input.semester_start());
        if (semesterStart != null && semesterStart.getDayOfWeek() != DayOfWeek.MONDAY) {
            throw new BizException(400, "第一教学周起始日期必须是周一");
        }
        var shifts = input.shifts().stream().collect(Collectors.groupingBy(Shift::day));
        var assignments = new HashMap<String, List<Shift>>();
        var usage = new HashMap<Integer, Integer>();
        var result = new ArrayList<Selection>();
        var parsedWeeks = new HashMap<String, java.util.Set<Integer>>();

        for (int i = 0; i < input.slots().size(); i++) {
            var slot = input.slots().get(i);
            LocalDate date = LocalDate.parse(slot.day());
            Long week = semesterStart == null ? null : Math.floorDiv(ChronoUnit.DAYS.between(semesterStart, date), 7) + 1;
            var free = new LinkedHashMap<Integer, Boolean>();
            if (date.getDayOfWeek().getValue() <= 5 && (week == null || week >= 1)) {
                for (var candidate : slot.candidates()) {
                    String text = candidate.weeks();
                    if (text == null || text.isBlank()) {
                        free.put(candidate.person(), candidate.bound());
                    } else if (week == null) {
                        throw new BizException(400, "这份无课表按教学周记录，请填写第一教学周的周一");
                    } else if (week <= 30 && parsedWeeks.computeIfAbsent(text,
                            value -> WeekRangeParser.parse(value, 30)).contains(week.intValue())) {
                        free.put(candidate.person(), candidate.bound());
                    }
                }
            }

            boolean blocked = false;
            var busy = new HashSet<Integer>();
            for (Shift shift : shifts.getOrDefault(slot.day(), List.of())) {
                if (!overlaps(slot.start(), slot.end(), shift.start(), shift.end())) continue;
                blocked |= shift.blocks_slot();
                busy.addAll(shift.busy());
            }
            var earlier = assignments.computeIfAbsent(slot.day(), day -> new ArrayList<>());
            for (Shift assignment : earlier) {
                if (!assignment.busy().isEmpty() && overlaps(slot.start(), slot.end(), assignment.start(), assignment.end())) {
                    blocked = true;
                    busy.addAll(assignment.busy());
                }
            }

            var unbound = new ArrayList<Integer>();
            var conflicting = new ArrayList<Integer>();
            var eligible = new ArrayList<Integer>();
            for (Map.Entry<Integer, Boolean> c : free.entrySet()) {
                if (!c.getValue()) unbound.add(c.getKey());
                else if (busy.contains(c.getKey())) conflicting.add(c.getKey());
                else eligible.add(c.getKey());
            }
            int limit = input.people_limit() == 0 ? eligible.size() : input.people_limit();
            int count = blocked ? 0 : Math.min(limit, eligible.size());
            List<Integer> picked;
            if (remote == null) {
                eligible.sort(Comparator.<Integer>comparingInt(person -> usage.getOrDefault(person, 0))
                        .thenComparingInt(Integer::intValue));
                picked = List.copyOf(eligible.subList(0, count));
            } else {
                var selection = remote.get(i);
                if (selection == null || selection.picked() == null) return null;
                picked = selection.picked();
                var distinct = new HashSet<>(picked);
                if (picked.size() != count || distinct.size() != count
                        || !new HashSet<>(eligible).containsAll(distinct)) return null;
            }
            int missing = Math.max(0, input.people_limit() - picked.size());
            var reasons = new ArrayList<String>();
            if (free.isEmpty()) reasons.add("NO_TIMETABLE");
            if (!unbound.isEmpty()) reasons.add("UNBOUND");
            if (!conflicting.isEmpty()) reasons.add("BUSY");
            if (blocked) reasons.add("EXISTING_SHIFT");
            if (missing > 0) reasons.add("INSUFFICIENT_CANDIDATES");
            var selection = new Selection(picked, unbound, conflicting, blocked, missing, reasons);
            if (remote != null && !selection.equals(remote.get(i))) return null;
            picked.forEach(person -> usage.merge(person, 1, Integer::sum));
            earlier.add(new Shift(slot.day(), slot.start(), slot.end(), false, picked));
            result.add(selection);
        }
        return result;
    }

    public static boolean overlaps(long start, long end, Long otherStart, Long otherEnd) {
        return otherStart == null || otherEnd == null || start < otherEnd && end > otherStart;
    }
}
