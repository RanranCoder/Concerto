package com.pams.module.routine.service;

import com.pams.common.OrgContext;
import com.pams.module.schedule.generator.FreeWeekFormatter;
import com.pams.module.schedule.generator.WeekRangeParser;
import com.pams.module.routine.dto.ActivityScheduleGenerateRequest;
import com.pams.module.schedule.python.PythonSchedulingClient;
import com.pams.module.schedule.python.PythonSchedulingClient.Planning;
import com.pams.module.schedule.python.PythonSchedulingClient.Shift;
import com.pams.module.schedule.python.PythonSchedulingClient.Slot;
import com.pams.module.schedule.python.ScheduleSelection;
import com.pams.module.schedule.service.FreeSlotMatcher;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

record ActivitySchedulePlan(Planning input, Long target, List<LocalDate> dates,
                            List<Window> windows, List<FreeSlotMatcher.Candidate> people) {
    record Existing(long id, String day, Long start, Long end, boolean blocksSlot, List<Long> busy) {
        boolean overlaps(LocalDate date, LocalTime startTime, LocalTime endTime) {
            return day.equals(date.toString())
                    && ScheduleSelection.overlaps(startTime.toNanoOfDay(), endTime.toNanoOfDay(), start, end);
        }
    }

    record Window(LocalDate date, int period, String label, LocalTime start, LocalTime end,
                  List<FreeSlotMatcher.Cell> cells, List<Long> existing) {}

    /** A replacement roster must be free throughout the entire existing shift. */
    ActivitySchedulePlan forRegeneration(ActivityScheduleGenerateRequest request, String version) {
        if (windows.isEmpty()) return this;
        var ordinals = new LinkedHashMap<String, Integer>();
        for (int i = 0; i < windows.size(); i++) {
            for (int j = 0; j < windows.get(i).cells().size(); j++) {
                ordinals.put(windows.get(i).cells().get(j).key(), input.slots().get(i).candidates().get(j).person());
            }
        }
        var cells = intersect(windows.stream().map(Window::cells).toList(), input.semester_start() != null);
        var candidates = cells.stream().map(cell -> new PythonSchedulingClient.Candidate(
                ordinals.get(cell.key()), cell.candidate().userId() != null, cell.weeks())).toList();
        LocalDate date = request.getStartDate();
        LocalTime start = request.getStartTime();
        LocalTime end = request.getEndTime();
        var reference = windows.getFirst();
        var window = new Window(date, reference.period(), reference.label(), start, end, cells,
                windows.stream().flatMap(part -> part.existing().stream()).distinct().toList());
        var slot = new Slot(date.toString(), start.toNanoOfDay(), end.toNanoOfDay(), candidates);
        var regenerated = new Planning(1, version, input.semester_start(), input.people_limit(),
                List.of(slot), input.shifts());
        return new ActivitySchedulePlan(regenerated, target, dates, List.of(window), people);
    }

    private static List<FreeSlotMatcher.Cell> intersect(List<List<FreeSlotMatcher.Cell>> slots, boolean semProvided) {
        if (slots.size() == 1) return slots.getFirst();
        int unrestricted = 1 << 30;
        int allWeeks = unrestricted - 1;
        var byPerson = new LinkedHashMap<String, Integer>();
        var source = new LinkedHashMap<String, FreeSlotMatcher.Cell>();
        for (int i = 0; i < slots.size(); i++) {
            var period = new LinkedHashMap<String, Integer>();
            for (var cell : slots.get(i)) {
                String weeks = cell.weeks();
                int mask = allWeeks | unrestricted;
                if (weeks != null && !weeks.isBlank()) {
                    if (!semProvided) {
                        throw new com.pams.common.BizException(400, "这份无课表按教学周记录，请填写第一教学周的周一");
                    }
                    mask = 0;
                    for (int week : WeekRangeParser.parse(weeks, 30)) {
                        if (week >= 1) mask |= 1 << (week - 1);
                    }
                }
                source.putIfAbsent(cell.key(), cell);
                period.merge(cell.key(), mask, (a, b) -> a | b);
            }
            if (i == 0) byPerson.putAll(period);
            else byPerson.replaceAll((id, mask) -> mask & period.getOrDefault(id, 0));
        }
        var result = new ArrayList<FreeSlotMatcher.Cell>();
        byPerson.forEach((id, mask) -> {
            if ((mask & allWeeks) == 0) return;
            var weeks = new java.util.HashSet<Integer>();
            for (int week = 1; week <= 30; week++) {
                if ((mask & (1 << (week - 1))) != 0) weeks.add(week);
            }
            String text = (mask & unrestricted) != 0 ? null : FreeWeekFormatter.format(weeks);
            result.add(new FreeSlotMatcher.Cell(id, source.get(id).candidate(), text));
        });
        return result;
    }

    static ActivitySchedulePlan capture(ActivityScheduleGenerateRequest request, Long target, boolean clip,
                                        FreeSlotMatcher.Cohort cohort, List<Existing> existing) {
        List<LocalDate> dates = request.getStartDate().datesUntil(request.getEndDate()).collect(Collectors.toCollection(ArrayList::new));
        dates.add(request.getEndDate());
        var windows = new ArrayList<Window>();
        var byKey = new LinkedHashMap<String, FreeSlotMatcher.Cell>();
        if (!cohort.calendars().isEmpty()) {
            for (LocalDate date : dates) {
                int weekday = date.getDayOfWeek().getValue();
                if (weekday > 5) continue;
                for (var period : cohort.periods()) {
                    if (!period.end().isAfter(request.getStartTime()) || !period.start().isBefore(request.getEndTime())) continue;
                    LocalTime start = clip && period.start().isBefore(request.getStartTime()) ? request.getStartTime() : period.start();
                    LocalTime end = clip && period.end().isAfter(request.getEndTime()) ? request.getEndTime() : period.end();
                    var overlapping = cohort.periods().stream()
                            .filter(other -> other.start().isBefore(end) && other.end().isAfter(start))
                            .map(other -> cohort.cells(other.number(), weekday)).toList();
                    var cells = intersect(overlapping, request.getSemesterStartDate() != null);
                    cells.forEach(cell -> byKey.putIfAbsent(cell.key(), cell));
                    var blocking = existing.stream().filter(Existing::blocksSlot)
                            .filter(shift -> shift.overlaps(date, start, end)).map(Existing::id).toList();
                    windows.add(new Window(date, period.number(), period.label(), start, end, cells, blocking));
                }
            }
        }
        var ordered = byKey.values().stream().sorted(Comparator.comparing((FreeSlotMatcher.Cell c) -> c.candidate().name())
                .thenComparing(FreeSlotMatcher.Cell::key)).toList();
        var codes = new LinkedHashMap<String, Integer>();
        for (var cell : ordered) codes.put(cell.key(), codes.size());
        var people = ordered.stream().map(FreeSlotMatcher.Cell::candidate).toList();
        var byUser = codes.entrySet().stream().filter(item -> people.get(item.getValue()).userId() != null)
                .collect(Collectors.toMap(item -> people.get(item.getValue()).userId(), Map.Entry::getValue));
        var slots = windows.stream().map(window -> new Slot(window.date().toString(), window.start().toNanoOfDay(),
                window.end().toNanoOfDay(), window.cells().stream().map(cell -> new PythonSchedulingClient.Candidate(
                        codes.get(cell.key()), cell.candidate().userId() != null, cell.weeks())).toList())).toList();
        var shifts = existing.stream().map(shift -> new Shift(shift.day(), shift.start(), shift.end(), shift.blocksSlot(),
                shift.busy().stream().map(byUser::get).filter(Objects::nonNull).sorted().toList())).toList();
        String semesterStart = request.getSemesterStartDate() == null ? null : request.getSemesterStartDate().toString();
        int limit = request.getPeoplePerSlot() == null ? 0 : Math.max(0, request.getPeoplePerSlot());

        // Include source identities and display metadata even though the worker only receives ordinal positions.
        var versionFields = new LinkedHashMap<String, Object>();
        versionFields.put("schema", 1);
        versionFields.put("org", OrgContext.getOrDefault());
        versionFields.put("target", target);
        versionFields.put("custom", request.getCustomActivityName());
        versionFields.put("departmentIds", request.getDeptIds());
        versionFields.put("semester", request.getSemester());
        versionFields.put("range", List.of(request.getStartDate().toString(), request.getEndDate().toString(),
                request.getStartTime().toString(), request.getEndTime().toString(), clip));
        versionFields.put("semesterStart", semesterStart);
        versionFields.put("peopleLimit", limit);
        versionFields.put("revisions", cohort.calendars().stream().map(calendar ->
                List.of(calendar.department(), calendar.revision())).toList());
        versionFields.put("people", people);
        versionFields.put("keys", codes.keySet());
        versionFields.put("periods", windows.stream().map(w -> List.of(w.period(), Objects.toString(w.label(), ""))).toList());
        versionFields.put("slots", slots);
        versionFields.put("currentShifts", existing);
        String version = PythonSchedulingClient.version(versionFields);
        return new ActivitySchedulePlan(new Planning(1, version, semesterStart, limit, slots, shifts),
                target, dates, windows, people);
    }
}
