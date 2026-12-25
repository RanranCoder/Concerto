import { createBrowserRouter, Link, Navigate, Outlet, useRouteError } from 'react-router-dom'
import { lazy, Suspense, useEffect } from 'react'
import type { ReactNode } from 'react'
import { useAuthStore } from '@/stores/auth'
import { useOrgStore } from '@/stores/org'
import { useAuthorizationSync } from '@/hooks/useAuthorizationSync'
import MainLayout from '@/layouts/MainLayout'
import DocumentTitle from '@/components/DocumentTitle'
import { RequirePerm } from '@/components/glass/RequireRole'

const Handovers = lazy(() => import('@/pages/admin/Handovers'))
const Login = lazy(() => import('@/pages/Login'))
const ActivateAccount = lazy(() => import('@/pages/ActivateAccount'))
const SigninScan = lazy(() => import('@/pages/signin/SigninScan'))
const Dashboard = lazy(() => import('@/pages/Dashboard'))
const Forbidden = lazy(() => import('@/pages/Forbidden'))
const Activities = lazy(() => import('@/pages/activity/ActivityList'))
const KnowledgeBase = lazy(() => import('@/pages/knowledge/KnowledgeBase'))

// 以下页面在后续 Task 逐一实现，路由先全量配好，未实现前用占位组件保证可访问不白屏
const ActivityDetail = lazy(() => import('@/pages/activity/ActivityDetail'))
const ActivityEdit = lazy(() => import('@/pages/activity/ActivityEdit'))
const Gantt = lazy(() => import('@/pages/activity/Gantt'))
const Schedules = lazy(() => import('@/pages/routine/ScheduleList'))
const MySchedules = lazy(() => import('@/pages/routine/MyScheduleList'))
const Attendance = lazy(() => import('@/pages/routine/AttendanceList'))
const ActivitySchedules = lazy(() => import('@/pages/routine/ActivityScheduleList'))
const FreeSchedules = lazy(() => import('@/pages/routine/FreeScheduleList'))
const CourseSchedule = lazy(() => import('@/pages/routine/CourseSchedule'))
const PartyMembers = lazy(() => import('@/pages/party/PartyMemberList'))
const PartyMemberDetail = lazy(() => import('@/pages/party/PartyMemberDetail'))
const PartyRosters = lazy(() => import('@/pages/party/PartyRosterList'))
const Articles = lazy(() => import('@/pages/content/ArticleList'))
const News = lazy(() => import('@/pages/content/NewsList'))
const Materials = lazy(() => import('@/pages/archive/MaterialList'))
const Templates = lazy(() => import('@/pages/archive/TemplateList'))
const Credits = lazy(() => import('@/pages/archive/CreditList'))
const Announcements = lazy(() => import('@/pages/archive/AnnouncementList'))
const GroupChats = lazy(() => import('@/pages/archive/GroupChatList'))
const Users = lazy(() => import('@/pages/admin/UserList'))
const PermissionManage = lazy(() => import('@/pages/admin/PermissionManage'))
const Settings = lazy(() => import('@/pages/admin/Settings'))
const NotificationList = lazy(() => import('@/pages/notification/NotificationList'))
const MemberList = lazy(() => import('@/pages/member/MemberList'))
const MemberDetail = lazy(() => import('@/pages/member/MemberDetail'))
const AgentHome = lazy(() => import('@/pages/agent/AgentHome'))
const AgentBenchmark = lazy(() => import('@/pages/admin/AgentBenchmark'))
const OrgRegister = lazy(() => import('@/pages/org/OrgRegister'))
const OrgStructure = lazy(() => import('@/pages/org/OrgStructure'))
const YouthWorkspace = lazy(() => import('@/pages/packs/YouthWorkspace'))
const VolunteerWorkspace = lazy(() => import('@/pages/packs/VolunteerWorkspace'))

export function RequireAuth({ children }: { children: ReactNode }) {
  useAuthorizationSync()
  const token = useAuthStore((s) => s.token)
  if (!token) return <Navigate to="/login" replace />
  return <>{children}</>
}

function PackRoute({ code, children }: { code: 'party' | 'youth' | 'volunteer'; children: ReactNode }) {
  const enabled = useOrgStore(s => s.enabledPacks.includes(code))
  const loaded = useOrgStore(s => s.loaded)
  const loadFailed = useOrgStore(s => s.loadFailed)
  if (loadFailed) return <div className="route-feedback" role="alert">
    <h1>暂时无法读取扩展功能状态</h1>
    <button type="button" onClick={() => void useOrgStore.getState().load()}>重试</button>
  </div>
  if (!loaded) return <div className="route-feedback" role="status">正在检查扩展功能…</div>
  if (!enabled) return <div className="route-feedback">
    <h1>当前组织未启用此功能</h1>
    <Link to="/">返回工作台</Link>
  </div>
  return <RequirePerm codes={[`${code}:view`]}>{children}</RequirePerm>
}

/** 公共页面也包含 lazy 组件，必须在 MainLayout 之外设置加载边界。 */
function RootLayout() {
  return (
    <>
      <DocumentTitle />
      <Suspense fallback={<div className="route-feedback" role="status" aria-live="polite">正在加载页面…</div>}>
        <Outlet />
      </Suspense>
    </>
  )
}

function RouteError() {
  const error = useRouteError()
  useEffect(() => { console.error('页面加载失败', error) }, [error])
  return <div className="route-feedback" role="alert">
    <h1>页面暂时无法显示</h1>
    <p>请重新加载页面，或返回登录后继续。</p>
    <button type="button" onClick={() => window.location.reload()}>重新加载</button>
    <Link to="/login" reloadDocument>返回登录</Link>
  </div>
}

export const router: ReturnType<typeof createBrowserRouter> = createBrowserRouter([
  {
    element: <RootLayout />,
    errorElement: <RouteError />,
    children: [
      { path: '/login', element: <Login /> },
      { path: '/activate-account', element: <ActivateAccount /> },
      // 注册组织：免登录公开访问（与 /login 同级，位于 MainLayout / RequireAuth 之外）
      { path: '/register', element: <OrgRegister /> },
      // 扫码签到落地页：免登录公开访问（与 /login 同级，位于 MainLayout / RequireAuth 之外）
      { path: '/signin/:token', element: <SigninScan /> },
      {
        path: '/',
        element: (
          <RequireAuth>
            <MainLayout />
          </RequireAuth>
        ),
        children: [
          { index: true, element: <Dashboard /> },

          // 灵思（Agent）：对话页对所有登录用户开放。
          // 注意：这里不加 RequirePerm —— 权限控制在**工具层**（D3 三层防护）：
          // 每个工具声明 requiredPermissions，ToolRegistry.dispatch 派发前断言，
          // 且 /api/agent/tools 只返回当前用户可见的工具。所以干事进来只会看到自己有权做的事。
          { path: '/agent', element: <AgentHome /> },

          // 多 Agent 协作不再是独立页面：它由灵思在标准模式下自动判定启用，
          // 协作过程（专家进度、审查结论）内联呈现在对话流的过程区。
          // 原 /agent/team 页面与路由已删除，见 docs/PAMS-协作内聚进灵思-修改计划.md

          // 活动管理（干事可看，删除/改状态后端已限制部长及以上）
          { path: '/activities', element: <RequirePerm codes={['activity:view']}><Activities /></RequirePerm> },
          { path: '/activities/:id', element: <RequirePerm codes={['activity:view']}><ActivityDetail /></RequirePerm> },
          { path: '/activities/:id/edit', element: <RequirePerm codes={['activity:edit']}><ActivityEdit /></RequirePerm> },
          { path: '/activities/:id/gantt', element: <RequirePerm codes={['task:view']}><Gantt /></RequirePerm> },

          // 排班考勤
          { path: '/routine/schedules', element: <RequirePerm codes={['schedule:view']}><Schedules /></RequirePerm> },
          { path: '/routine/my-schedules', element: <RequirePerm codes={['schedule:self:view']}><MySchedules /></RequirePerm> },
          { path: '/routine/attendance', element: <RequirePerm codes={['attendance:view','attendance:self:view']}><Attendance /></RequirePerm> },
          { path: '/routine/activity-schedules', element: <RequirePerm codes={['schedule:view']}><ActivitySchedules /></RequirePerm> },
          { path: '/routine/course-schedule', element: <RequirePerm codes={['course:self:manage','course:manage']}><CourseSchedule /></RequirePerm> },
          { path: '/routine/free-schedules', element: <RequirePerm codes={['schedule:free_table']}><FreeSchedules /></RequirePerm> },

          // 成员管理（敏感名单，仅拥有 member:view 权限码的角色可见）
          {
            path: '/members',
            element: <RequirePerm codes={['member:view']}><Outlet /></RequirePerm>,
            children: [
              { path: '', element: <MemberList /> },
              { path: ':id', element: <MemberDetail /> },
            ],
          },

          // 党务台账（敏感，部长及以上；干事读已脱敏，仍隐藏入口）
          {
            path: '/party',
            element: <PackRoute code="party"><Outlet /></PackRoute>,
            children: [
              { path: 'members', element: <PartyMembers /> },
              { path: 'members/:id', element: <PartyMemberDetail /> },
              { path: 'rosters', element: <PartyRosters /> },
            ],
          },
          { path: '/youth', element: <PackRoute code="youth"><YouthWorkspace /></PackRoute> },
          { path: '/volunteer', element: <PackRoute code="volunteer"><VolunteerWorkspace /></PackRoute> },
          { path: '/volunteer/:id', element: <PackRoute code="volunteer"><VolunteerWorkspace /></PackRoute> },

          // 内容宣传（推文干事可看；新闻稿入口部长及以上显示）
          { path: '/content/articles', element: <RequirePerm codes={['content:view']}><Articles /></RequirePerm> },
          { path: '/content/news', element: <RequirePerm codes={['content:view']}><News /></RequirePerm> },

          // 档案资产
          { path: '/archive/materials', element: <RequirePerm codes={['material:view']}><Materials /></RequirePerm> },
          { path: '/archive/templates', element: <RequirePerm codes={['template:view']}><Templates /></RequirePerm> },
          { path: '/archive/credits', element: <RequirePerm codes={['quality:view']}><Credits /></RequirePerm> },
          { path: '/archive/announcements', element: <RequirePerm codes={['notice:view']}><Announcements /></RequirePerm> },
          { path: '/archive/group-chats', element: <RequirePerm codes={['chat:view']}><GroupChats /></RequirePerm> },

          // 通知中心
          { path: '/handovers', element: <Handovers /> },
          { path: '/notifications', element: <NotificationList /> },

          // 知识库（V27）：灵思「对话」档位能检索到的全部资料。
          // kb:read 种子给了全部角色 —— 知识问答本身人人可用，
          // 能看到哪些内容由各知识源的可见范围决定，不由这个码决定（与 /agent 同一立场）。
          {
            path: '/knowledge',
            element: <RequirePerm codes={['kb:read']}><KnowledgeBase /></RequirePerm>,
          },

          // 组织架构：ADMIN（主任 / 指导老师）可编辑本组织架构树
          {
            path: '/org/structure',
            element: <RequirePerm codes={['org:manage', 'org:structure:manage']}><OrgStructure /></RequirePerm>,
          },

          // 用户管理：拥有 user:view 权限码可访问（默认主任/指导老师）
          { path: '/admin/users', element: <RequirePerm codes={['user:view']}><Users /></RequirePerm> },
          // 权限管理：拥有 user:permission 权限码可访问（默认仅指导老师，可由指导老师在权限管理页开放给主任）
          { path: '/admin/permissions', element: <RequirePerm codes={['role:view']}><PermissionManage /></RequirePerm> },
          // 系统设置：仅主任/指导老师可访问
          { path: '/admin/settings', element: <RequirePerm codes={['org:manage']}><Settings /></RequirePerm> },
          // 对比评估实验（E 批次）：仅主任/指导老师可访问
          { path: '/admin/benchmark', element: <RequirePerm codes={['org:manage']}><AgentBenchmark /></RequirePerm> },

          { path: '/403', element: <Forbidden /> },
          { path: '*', element: <Navigate to="/" replace /> },
        ],
      },
    ],
  },
])
