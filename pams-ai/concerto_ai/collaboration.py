"""Stateless planning over the durable run snapshot supplied by Java."""

from concerto.contracts.agent.v1.collaboration_pb2 import CollabDecision, CollabPlan

EXPERTS = {
    "retrieval": ("查 找 多少 哪些 情况 进度 ? ？", "只检索相关数据与知识，保留工具实际返回的实体 ID、日期、地点和来源。不要代写正文或把准备事项当成已登记事实。"),
    "planning": ("策划 方案 议程", "产出活动方案 / 策划书章节草稿"),
    "writing": ("推文 新闻 报道 公告 稿件", "根据原任务和上游事实，使用已有工具生成可确认的推文草稿或公告发布预览；纯文本不是待确认清单。不要重复检索已明确的实体事实。不宣称已支持独立新闻稿和公告草稿"),
    "scheduling": ("排班 值班 任务分解 座位", "生成排班 / 筹备任务"),
    "data": ("加分 素拓 通知 建成员 导入", "批量事务（先出拟执行清单）"),
}


def plan(request):
    selected = [name for name, (words, _) in EXPERTS.items()
                if any(word in request.goal for word in words.split())] or ["retrieval"]
    result = CollabPlan()
    positions = {}
    reads = []
    for name in selected:
        if name not in request.enabled:
            continue
        if name == "retrieval":
            instructions = [EXPERTS[name][1]]
            if "活动" in request.goal and any(word in request.goal for word in ("我的待办", "本人待办")):
                instructions = ["仅查询活动资料，保留工具实际返回的实体 ID、日期、地点和来源。",
                                "仅查询本人的待办，保留工具实际返回的任务 ID 和截止日期。"]
            for instruction in instructions:
                result.steps.add(expert=name, instruction=instruction)
                reads.append(len(result.steps))
            continue
        deps = reads.copy()
        if name == "writing" and "planning" in positions:
            deps.append(positions["planning"])
        result.steps.add(expert=name, instruction=EXPERTS[name][1], dependencies=deps)
        positions[name] = len(result.steps)
    if "reviewer" in request.enabled and positions.keys() & {"writing", "planning", "data"}:
        result.steps.add(expert="reviewer", instruction="对产物做完整性 / 事实 / 合规审查，结合业务回执汇总结果。",
                         dependencies=[*reads, *positions.values()])
    return result


def advance(snapshot):
    nodes = {node.key: node for node in snapshot.nodes}
    if (not snapshot.lease or snapshot.run_id <= 0 or not 1 <= snapshot.capacity <= 4
            or not 1 <= len(nodes) <= 6 or len(nodes) != len(snapshot.nodes)
            or len({n.id for n in nodes.values()}) != len(nodes)):
        raise ValueError()
    decision = CollabDecision(run_id=snapshot.run_id, version=snapshot.version, lease=snapshot.lease)
    ancestors = {}
    for key, node in nodes.items():
        if (node.id <= 0 or node.revision < 1 or node.attempt < 0
                or any(dep not in ancestors for dep in node.dependencies)):
            raise ValueError()
        inputs = set(node.dependencies)
        for dep in node.dependencies:
            inputs.update(ancestors[dep])
        ancestors[key] = inputs
        if node.has_output:
            # Put the review verdict first, followed by the evidence in plan order.
            if node.expert == "reviewer":
                decision.findings.insert(0, node.id)
            else:
                decision.findings.append(node.id)
        if (node.status == "QUEUED" and not node.action_id and len(decision.batch) < snapshot.capacity
                and all(nodes[dep].status == "SUCCESS" for dep in inputs)):
            decision.batch.add(id=node.id, inputs=[nodes[k].id for k in sorted(inputs)])
    return decision
