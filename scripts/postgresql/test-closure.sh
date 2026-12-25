#!/usr/bin/env bash
# Run only on a fresh, disposable clone of closure-v86.sql upgraded to V91.
set -euo pipefail
cd "$(dirname "$0")"
[[ ${PGHOST:-} == 127.0.0.1 && ${PGDATABASE:-} == pams_acceptance_closure_flags ]] || exit 2
sql=(psql -XAtq -v ON_ERROR_STOP=1)
[[ $("${sql[@]}" -c "SELECT current_database()") == "$PGDATABASE" ]] || exit 2
audit() { "${sql[@]}" -U pams_candidate "$@" -f audit-closure.sql; }
summary=$(audit)
[[ $summary == "$(audit -v details=0)" && $summary == "$(audit -v details=false)" ]]
grep -Fxq '901|MEMBER_NAME_COLLISION|3' <<<"$summary"
grep -Fxq '901|CREDIT_PROJECT||1|1.00' <<<"$summary"
grep -Fxq '902|CREDIT_PROJECT||1|2.00' <<<"$summary"
details=$(audit -v details=1)
grep -Fxq '901|MEMBER_NAME_COLLISION|901' <<<"$details"

link() {
  "${sql[@]}" -U pams_migrator -v org=901 -v actor=901 -v batch=flagtest \
    -v member=902 -v account=903 -v start=2026-01-01 -v finish='' "$@" -f closure-links.sql
}
state() {
  "${sql[@]}" -U pams_candidate -c "SELECT source,revision FROM pams.member_account_link WHERE org_id=901 AND member_id=902"
}
initial=$(state)
[[ -z $initial ]]
link
link -v undo=0
[[ $(state) == 'audit:flagtest|0' ]]
if error=$(link -v undo=invalid 2>&1); then exit 1; fi
[[ $error == *"undo must be 0 or 1"* ]]
[[ $(state) == 'audit:flagtest|0' ]]
link -v undo=1
link -v undo=1
[[ $(state) == 'void:O:flagtest|1' ]]
# Synthetic records on the disposable clone exercise the extra audit totals.
"${sql[@]}" -U pams_migrator <<'SQL'
SET search_path=pams;
INSERT INTO activity(id,name,org_id,status,cancelled_at) VALUES(902,'fixture',902,'ASSIGNED',now());
INSERT INTO task(activity_id,name,org_id,status,assignee_user_id)
VALUES(902,'fixture',902,'TODO',902),(902,'fixture',902,'TODO',902);
INSERT INTO member(id,session_id,org_id,name,position,status) VALUES(906,902,902,'fixture','STAFF','ACTIVE');
INSERT INTO credit_record(org_id,person_name,credit,project,project_code)
VALUES(902,'fixture',3,'fixture','PARTICIPATE');
SQL
totals=$(audit)
for row in '902|DISABLED_OWNER|1' '902|MEMBER_NO_MISSING|1' '902|ACTIVITY|CANCELLED|1' '902|OPEN_TASK|2' '901|OPEN_SHIFT|1' '902|CREDIT_PROJECT|PARTICIPATE|1|3.00'; do
  grep -Fxq "$row" <<<"$totals"
done
echo 'Closure flags and totals passed'
