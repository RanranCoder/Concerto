import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawnSync } from 'node:child_process';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..');

const modes = process.argv.slice(2);
if (modes.length > 1 || (modes.length === 1 && modes[0] !== 'postgresql-test')) {
  throw Error('Usage: node scripts/notification-acceptance/run.mjs [postgresql-test]');
}

const url=process.env.PAMS_PG_ACCEPTANCE_URL;
const user=process.env.PAMS_PG_ACCEPTANCE_USER;
const password=process.env.PAMS_PG_ACCEPTANCE_PASSWORD;
if(!url || !/^jdbc:postgresql:\/\/127\.0\.0\.1:[0-9]+\/pams_acceptance_[a-zA-Z0-9_]+$/.test(url) || !user || !password) {
  throw Error('A migrated local pams_acceptance_* database and runtime credentials are required');
}
const tests='NotificationPolicyTest,NotificationPolicyHttpTest,NotificationServiceTest,NotificationStageThreeTest,MaintenanceNoticeTest,NotificationReminderTest,NotificationStreamHttpTest,PendingWorkTest,PostgresqlBusinessTest,RoutinePostgresqlConcurrencyTest';
const args=['-B','-pl','pams-backend',`-Dtest=${tests}`,'test'];
const windows=process.platform==='win32';
const result=spawnSync(windows?'C:\\dev\\Git\\bin\\bash.exe':'mvn',
  windows?['-c',`mvn ${args.join(' ')}`]:args,
  {cwd:root,stdio:'inherit',env:{...process.env,
    SPRING_CONFIG_IMPORT:'optional:file:./acceptance-empty.properties',
    SPRING_DATASOURCE_URL:`${url}?currentSchema=pams&stringtype=unspecified`,
    SPRING_DATASOURCE_USERNAME:user,
    SPRING_DATASOURCE_PASSWORD:password,
    SPRING_DATASOURCE_DRIVER_CLASS_NAME:'org.postgresql.Driver',
    SPRING_FLYWAY_ENABLED:'false',
    PAMS_POSTGRESQL_ACCEPTANCE:'1',
    PAMS_TEST_AGENT_PROVIDER:'stub'
  }});
if(result.error) throw result.error;
process.exit(result.status??1);
