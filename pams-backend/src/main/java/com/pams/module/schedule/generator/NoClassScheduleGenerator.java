package com.pams.module.schedule.generator;

import com.pams.module.schedule.python.PythonSchedulingClient;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.stream.IntStream;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** 把多个人的课程表组装成"无课表"网格：6 行节次 x 周一~周五，每格列出每人空闲周。 */
public final class NoClassScheduleGenerator {

    public static final String[] PERIOD_LABELS = {"第一二节","第三四节","第五六节","第七八节","第九十节","第十一十二节"};
    public static final String[] HALF_DAYS = {"上午","上午","下午","下午","晚上","晚上"};

    private NoClassScheduleGenerator() {}

    public static List<NoClassScheduleRow> build(List<PersonTimetable> people, int maxWeek) {
        List<NoClassScheduleRow> rows = new ArrayList<>();
        for (int period = 1; period <= 6; period++) {
            Map<Integer, List<NoClassScheduleCell>> cells = new TreeMap<>();
            for (int day = 1; day <= 5; day++) {
                List<NoClassScheduleCell> dayCells = new ArrayList<>();
                for (PersonTimetable p : people) {
                    List<Course> courses = p.timetable().getOrDefault(new SlotKey(day, period), List.of());
                    String text = FreeWeekFormatter.format(FreeWeekCalculator.freeWeeksForSlot(courses, maxWeek));
                    dayCells.add(new NoClassScheduleCell(p.name(), text));
                }
                dayCells.sort(Comparator.comparing(NoClassScheduleCell::name));
                cells.put(day, dayCells);
            }
            rows.add(new NoClassScheduleRow(period, PERIOD_LABELS[period - 1], HALF_DAYS[period - 1], cells));
        }
        return rows;
    }
    public static List<NoClassScheduleRow> build(List<PersonTimetable> people, int maxWeek,
                                                  PythonSchedulingClient client) {
        var busy = people.stream().map(person -> IntStream.range(0, 30).mapToObj(index -> {
            var slot = new SlotKey(index % 5 + 1, index / 5 + 1);
            int bitmap = 0;
            for (var course : person.timetable().getOrDefault(slot, List.of())) {
                for (int week : course.weeks()) {
                    if (week >= 1 && week <= maxWeek) bitmap |= 1 << (week - 1);
                }
            }
            return bitmap;
        }).toList()).toList();
        String version = PythonSchedulingClient.version(List.of(1, maxWeek, busy));
        var result = client.availability(new PythonSchedulingClient.Availability(1, version, maxWeek, busy));
        int allWeeks = (1 << maxWeek) - 1;
        if (result == null || result.schema_version() != 1 || !version.equals(result.input_version())
                || result.free() == null || result.free().size() != people.size()) {
            return build(people, maxWeek);
        }
        for (int i = 0; i < busy.size(); i++) {
            var masks = result.free().get(i);
            if (masks == null || masks.size() != 30) return build(people, maxWeek);
            for (int j = 0; j < masks.size(); j++) {
                Integer free = masks.get(j);
                if (free == null || free != (allWeeks ^ busy.get(i).get(j))) return build(people, maxWeek);
            }
        }
        List<NoClassScheduleRow> rows = new ArrayList<>();
        for (int period = 1; period <= 6; period++) {
            Map<Integer, List<NoClassScheduleCell>> cells = new TreeMap<>();
            for (int day = 1; day <= 5; day++) {
                var dayCells = new ArrayList<NoClassScheduleCell>();
                for (int i = 0; i < people.size(); i++) {
                    int mask = result.free().get(i).get((period - 1) * 5 + day - 1);
                    var weeks = new HashSet<Integer>();
                    for (int week = 1; week <= maxWeek; week++) {
                        if ((mask & (1 << (week - 1))) != 0) weeks.add(week);
                    }
                    dayCells.add(new NoClassScheduleCell(people.get(i).name(), FreeWeekFormatter.format(weeks)));
                }
                dayCells.sort(Comparator.comparing(NoClassScheduleCell::name));
                cells.put(day, dayCells);
            }
            rows.add(new NoClassScheduleRow(period, PERIOD_LABELS[period - 1], HALF_DAYS[period - 1], cells));
        }
        return rows;
    }
}
