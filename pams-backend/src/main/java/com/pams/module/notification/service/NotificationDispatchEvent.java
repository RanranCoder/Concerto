package com.pams.module.notification.service;

import com.fasterxml.jackson.annotation.JsonProperty;

record NotificationDispatchEvent(
    @JsonProperty("event_id") String eventId,
    @JsonProperty("job_id") long jobId,
    @JsonProperty("dispatch_version") long version,
    @JsonProperty("org_id") long orgId,
    @JsonProperty("type") Kind kind,
    @JsonProperty("schema_version") int schemaVersion,
    @JsonProperty("trace_id") String traceId) {

  enum Kind { WORK, DEAD }

  static NotificationDispatchEvent create(long orgId, long jobId, long version, Kind kind) {
    String traceId = "notification.outbox." + jobId;
    return new NotificationDispatchEvent(traceId + "." + version, jobId, version, orgId, kind, 1, traceId);
  }

  boolean validWork(String messageId) {
    return orgId > 0 && jobId > 0 && version > 0 && kind == Kind.WORK
        && equals(create(orgId, jobId, version, Kind.WORK)) && eventId.equals(messageId);
  }
}
