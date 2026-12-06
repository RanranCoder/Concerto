package com.pams.module.notification.event;

public class SigninCompletedEvent {
    private final Long activityId;
    private final long signed;
    private final long expected;
    private final boolean formal;

    public SigninCompletedEvent(Long activityId, long signed, long expected, boolean formal) {
        this.activityId = activityId;
        this.signed = signed;
        this.expected = expected;
        this.formal = formal;
    }

    public Long getActivityId() { return activityId; }
    public long getSigned() { return signed; }
    public long getExpected() { return expected; }
    public boolean isFormal() { return formal; }
}
