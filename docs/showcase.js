const steps = {
  diagnose: {
    title: '从真实作答中选复习重点',
    description: 'Spring Boot 按时段和课节筛选最新作答，统计同一题答错的次数。诊断 Agent 在可用候选中选一个重点，并把主题和允许检索的资料传给下一步。',
    label: '诊断输出示例',
    example: '复习重点   整数除法\n原题       7 / 2 的结果是什么\n学生选项   3.5\n正确结果   3'
  },
  retrieve: {
    title: 'RAG 在出题前检索课内原文',
    description: 'LangGraph 用诊断确定的复习主题调用 FastMCP。BM25 在该知识点对应的课内资料里排序，命中的原文和出处传给后续出题与审题阶段。',
    label: 'RAG 检索输入与返回示例',
    example: '课节     变量、类型和表达式\n主题     整数除法\n原文     两侧均为 int 时，除法结果为整型。'
  },
  author: {
    title: '用原文构造题干和标准答案',
    description: '出题 Agent 根据证据选考点，并给出三个干扰项。程序用原文构造题干、答案和解析。每道草稿拥有自己的题号，供后续审查和修改。',
    label: '题目示例',
    example: '题干   ____：两侧均为 int 时，除法结果为整型。\n答案   整数除法\n其他选项   浮点除法、向下取整、求余运算'
  },
  review: {
    title: '只修被退回的题',
    description: '审题 Agent 检查答案是否唯一、题干是否泄露答案，以及题目是否符合主题。如果第 2 题的干扰项与正确答案难以区分，图的条件边只把第 2 题送回出题 Agent。',
    label: '按题号返回的判定示例',
    example: '第 1 题   通过\n第 2 题   选项区分度不足，退回修改\n复审范围   仅第 2 题，最多返工一轮'
  },
  save: {
    title: '核对出处并保存测验',
    description: '程序复核题目数量、选项和引用。校验通过后保存测验和模型执行轨迹。复习页保留原作答入口，交卷后可以查看每题依据。',
    label: '页面可以回看的内容',
    example: '学习诊断 → RAG 检索 → 出题 → 审题 → 校验\n模型阶段   耗时、输入 Token、输出 Token\n复习依据   原作答、资料片段和题目解析'
  }
};

const tabs = [...document.querySelectorAll('[data-stage]')];
const panel = document.querySelector('#flow-panel');

function activate(tab, focus = false) {
  const stage = steps[tab.dataset.stage];
  if (!stage) return;
  for (const item of tabs) {
    const selected = item === tab;
    item.setAttribute('aria-selected', String(selected));
    item.tabIndex = selected ? 0 : -1;
  }
  panel.setAttribute('aria-labelledby', tab.id);
  document.querySelector('#stage-title').textContent = stage.title;
  document.querySelector('#stage-description').textContent = stage.description;
  document.querySelector('#stage-label').textContent = stage.label;
  document.querySelector('#stage-example').textContent = stage.example;
  if (focus) tab.focus();
}

tabs.forEach((tab, index) => {
  tab.addEventListener('click', () => activate(tab));
  tab.addEventListener('keydown', (event) => {
    const next = {
      ArrowLeft: (index - 1 + tabs.length) % tabs.length,
      ArrowRight: (index + 1) % tabs.length,
      Home: 0,
      End: tabs.length - 1
    }[event.key];
    if (next === undefined) return;
    event.preventDefault();
    activate(tabs[next], true);
  });
});
