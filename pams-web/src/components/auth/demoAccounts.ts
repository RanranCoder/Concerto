// 对应 scripts/concerto-demo/postgresql.sql 中的协奏演示组织账号。

export type DemoAccount = {
  username: string
  password: string
  name: string
  dept: string
  position: string
  role: string
}

export type DemoCatalog = {
  quickLogin?: boolean
  orgName: string
  password: string
  accounts: DemoAccount[]
}

const DEMO_PASSWORD = "123456"

const DEMO_ACCOUNTS: DemoAccount[] = [
  {
    username: "admin",
    password: DEMO_PASSWORD,
    name: "陈知远",
    dept: "主任",
    position: "主任",
    role: "主任",
  },
  {
    username: "media",
    password: DEMO_PASSWORD,
    name: "林若宁",
    dept: "宣传部",
    position: "宣传部长",
    role: "宣传部长",
  },
  {
    username: "media01",
    password: DEMO_PASSWORD,
    name: "苏言",
    dept: "宣传部",
    position: "干事",
    role: "干事",
  },
  {
    username: "media02",
    password: DEMO_PASSWORD,
    name: "宋雨桐",
    dept: "宣传部",
    position: "干事",
    role: "干事",
  },
  {
    username: "media03",
    password: DEMO_PASSWORD,
    name: "叶星辰",
    dept: "宣传部",
    position: "干事",
    role: "干事",
  },
  {
    username: "media04",
    password: DEMO_PASSWORD,
    name: "唐悦",
    dept: "宣传部",
    position: "干事",
    role: "干事",
  },
  {
    username: "org",
    password: DEMO_PASSWORD,
    name: "周明轩",
    dept: "组织部",
    position: "组织部长",
    role: "组织部长",
  },
  {
    username: "org01",
    password: DEMO_PASSWORD,
    name: "顾嘉宁",
    dept: "组织部",
    position: "干事",
    role: "干事",
  },
  {
    username: "org02",
    password: DEMO_PASSWORD,
    name: "沈亦航",
    dept: "组织部",
    position: "干事",
    role: "干事",
  },
  {
    username: "org03",
    password: DEMO_PASSWORD,
    name: "江小满",
    dept: "组织部",
    position: "干事",
    role: "干事",
  },
  {
    username: "org04",
    password: DEMO_PASSWORD,
    name: "陆言川",
    dept: "组织部",
    position: "干事",
    role: "干事",
  },
  {
    username: "secretary",
    password: DEMO_PASSWORD,
    name: "许清禾",
    dept: "秘书处",
    position: "秘书长",
    role: "秘书长",
  },
  {
    username: "sec01",
    password: DEMO_PASSWORD,
    name: "方可欣",
    dept: "秘书处",
    position: "干事",
    role: "干事",
  },
  {
    username: "sec02",
    password: DEMO_PASSWORD,
    name: "夏沐阳",
    dept: "秘书处",
    position: "干事",
    role: "干事",
  },
  {
    username: "sec03",
    password: DEMO_PASSWORD,
    name: "白静宜",
    dept: "秘书处",
    position: "干事",
    role: "干事",
  },
  {
    username: "sec04",
    password: DEMO_PASSWORD,
    name: "韩景行",
    dept: "秘书处",
    position: "干事",
    role: "干事",
  },
]

export const LOCAL_DEMO_CATALOG: DemoCatalog = {
  orgName: '协奏演示组织',
  password: DEMO_PASSWORD,
  accounts: DEMO_ACCOUNTS,
}

export async function loadDemoCatalog(signal: AbortSignal): Promise<DemoCatalog | null> {
  const response = await fetch('/demo-accounts.json', { cache: 'no-store', redirect: 'error', signal })
  if (!response.ok || !response.headers.get('content-type')?.includes('application/json')) return null

  type AccountData = Omit<DemoAccount, 'password'>
  const value: { quickLogin?: unknown; orgName?: unknown; password?: unknown; accounts?: unknown } | null = await response.json()
  if (!value || typeof value.orgName !== 'string' || !value.orgName.trim()
    || typeof value.password !== 'string' || !value.password || !Array.isArray(value.accounts)
    || !value.accounts.length || !value.accounts.every((account): account is AccountData =>
      account !== null && typeof account === 'object'
      && ['username', 'name', 'dept', 'position', 'role'].every((key) =>
        typeof account[key] === 'string' && account[key].trim().length > 0))) return null

  const { orgName, password, accounts } = value
  return {
    quickLogin: import.meta.env.DEV && value.quickLogin === true,
    orgName,
    password,
    accounts: accounts.map(({ username, name, dept, position, role }) => ({
      username, name, dept, position, role, password,
    })),
  }
}
