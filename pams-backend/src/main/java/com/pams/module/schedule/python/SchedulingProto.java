package com.pams.module.schedule.python;

import com.pams.contracts.scheduling.v1.Candidate;
import com.pams.contracts.scheduling.v1.Date;
import com.pams.contracts.scheduling.v1.ExistingShift;
import com.pams.contracts.scheduling.v1.PlanActivityRequest;
import com.pams.contracts.scheduling.v1.PlanActivityResponse;
import com.pams.contracts.scheduling.v1.Slot;
import com.pams.contracts.scheduling.v1.TimeWindow;
import com.pams.contracts.scheduling.v1.UnassignedReason;
import com.pams.module.schedule.generator.WeekRangeParser;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;

final class SchedulingProto {
    private SchedulingProto() {}

    static PlanActivityRequest request(PythonSchedulingClient.Planning input) {
        var request = PlanActivityRequest.newBuilder().setInputVersion(input.input_version())
                .setPeopleLimit(input.people_limit());
        if (input.semester_start() != null) request.setSemesterStart(date(input.semester_start()));

        var masks = new HashMap<String, Integer>();
        for (var slot : input.slots()) {
            var converted = Slot.newBuilder().setWindow(TimeWindow.newBuilder().setDay(date(slot.day()))
                    .setStartNanos(slot.start()).setEndNanos(slot.end()));
            for (var person : slot.candidates()) {
                var candidate = Candidate.newBuilder().setPerson(person.person()).setBound(person.bound());
                if (person.weeks() != null && !person.weeks().isBlank()) {
                    candidate.setFreeWeekMask(masks.computeIfAbsent(person.weeks(), SchedulingProto::weekMask));
                }
                converted.addCandidates(candidate);
            }
            request.addSlots(converted);
        }
        for (var shift : input.shifts()) {
            var converted = ExistingShift.newBuilder().setDay(date(shift.day())).setBlocksSlot(shift.blocks_slot())
                    .addAllBusyPeople(shift.busy());
            if (shift.start() != null) converted.setStartNanos(shift.start());
            if (shift.end() != null) converted.setEndNanos(shift.end());
            request.addShifts(converted);
        }
        return request.build();
    }

    static PythonSchedulingClient.PlanningResult result(PlanActivityResponse response) {
        var selections = new ArrayList<PythonSchedulingClient.Selection>();
        for (var slot : response.getSlotsList()) {
            var reasons = new ArrayList<String>();
            for (var reason : slot.getReasonsList()) {
                if (reason == UnassignedReason.UNRECOGNIZED || reason == UnassignedReason.UNASSIGNED_REASON_UNSPECIFIED) {
                    return null;
                }
                reasons.add(reason.name().substring("UNASSIGNED_REASON_".length()));
            }
            selections.add(new PythonSchedulingClient.Selection(slot.getPickedList(), slot.getUnboundList(),
                    slot.getConflictingList(), slot.getBlocked(), slot.getMissing(), reasons));
        }
        return new PythonSchedulingClient.PlanningResult(1, response.getInputVersion(), selections);
    }

    private static Date date(String text) {
        var value = LocalDate.parse(text);
        return Date.newBuilder().setYear(value.getYear()).setMonth(value.getMonthValue()).setDay(value.getDayOfMonth()).build();
    }

    private static int weekMask(String text) {
        int mask = 0;
        for (int week : WeekRangeParser.parse(text, 30)) {
            if (week >= 1) mask |= 1 << (week - 1);
        }
        return mask;
    }
}
