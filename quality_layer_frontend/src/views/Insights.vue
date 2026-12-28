<template>
  <main class="qm">
    <header>
      <div><small>QUALITYMIND</small><h2>智能分析</h2></div>
      <el-switch v-model="ai" :disabled="busy || !options.enabled" active-text="模型辅助" inactive-text="本地模式"/>
    </header>
    <p v-if="ai">将向已配置的模型发送输入内容，分层时附案例标签和相似度。请勿输入内部或个人信息。</p>
    <p v-else>本地按固定句式查数，分层按历史文本匹配。{{ options.enabled ? '' : '后端未配置模型。' }}</p>
    <el-radio-group v-model="mode" :disabled="busy">
      <el-radio-button label="query">需求统计</el-radio-button>
      <el-radio-button label="suggest">分层建议</el-radio-button>
    </el-radio-group>
    <section v-if="mode==='query'">
      <h3>你想了解哪些需求？</h3>
      <div class="line">
        <el-select v-model="region" clearable placeholder="全部区域" style="width:160px" :disabled="busy">
          <el-option v-for="r in options.regions" :key="r" :value="r" :label="r"/>
        </el-select>
        <el-input v-model="question" maxlength="500" :disabled="busy" @keyup.enter="run()" />
        <el-button type="primary" :loading="busy" @click="run()">查数</el-button>
      </div>
      <div class="examples">
        <button v-for="q in examples" :key="q" :disabled="busy" @click="question=q;run()">{{q}}</button>
      </div>
      <p>按创建日期筛选，已完成和逾期均按当前状态统计。周报从周一开始。</p>
    </section>
    <section v-else>
      <h3>描述一条待评估需求</h3>
      <el-input v-model="description" type="textarea" :rows="4" :disabled="busy" maxlength="500" show-word-limit
        placeholder="例如，学生首页公告增加分类和置顶展示"/>
      <p>检索最近 500 条有分层结论的需求，最多展示 3 条。仅供参考，不会修改业务数据。</p>
      <el-button type="primary" :loading="busy" @click="run()">获取建议</el-button>
    </section>
    <el-alert v-if="error" :title="error" type="warning" :closable="false"/>
    <section v-if="result && mode==='query'">
      <header><h3>{{result.plan.period}} · 按{{result.plan.dimension}}分组</h3>
        <el-button @click="download">下载简报</el-button></header>
      <p>{{result.source}} · {{result.region || '全部区域'}} · {{result.window.start || '最早记录'}} 至 {{result.window.end}}</p>
      <div class="summary">{{result.summary}}</div>
      <div v-if="result.rows.length" class="scroll">
        <table>
          <thead><tr><th>{{result.plan.dimension}}</th><th>需求量</th><th>已完成</th><th>当前逾期</th><th>团队介入</th></tr></thead>
          <tbody><tr v-for="(r,i) in result.rows" :key="i">
            <td>{{r.name}}</td><td><i :style="{width: (r.total/result.rows[0].total*65)+'%'}"/>{{r.total}}</td>
            <td>{{r.completed}}</td><td :class="{risk:r.overdue}">{{r.overdue}}</td><td>{{r.joined}}</td>
          </tr></tbody>
        </table>
      </div>
    </section>
    <section v-else-if="result">
      <small>{{result.source}}</small><h3>{{result.suggestion}}</h3>
      <div class="summary">{{result.reason}}</div>
      <p v-if="result.evidence.length">匹配度表示文本相似程度，不代表建议正确率。</p>
      <div v-for="e in result.evidence" :key="e.id" class="case">
        <strong>#{{e.id}}　{{e.title}}</strong><span>{{e.label}} · 匹配度 {{e.similarity}}%</span>
      </div>
    </section>
  </main>
</template>
<script setup>
import { ref, onMounted, watch } from 'vue'
import request from '@/utils/request'

const options = ref({enabled:false,regions:[]})
const mode = ref('query'), busy = ref(false), ai = ref(false)
const question = ref('本周各区域需求量'), region = ref(''), description = ref('')
const result = ref(null), error = ref('')
const examples = ['本周各区域需求量','上周各研发负责人需求量','本月分层结论分布','全部区域需求量']
watch([mode,ai,region,question,description], () => { result.value=null; error.value='' },{flush:'sync'})
onMounted(async()=>{
  try { options.value = (await request.get('/insights/options')).data }
  catch { error.value='无法读取区域与模型设置，请检查后端连接。' }
})
async function run(){
  if(busy.value) return
  busy.value=true
  result.value=null
  error.value=''
  try {
    const text = mode.value==='query' ? question.value : description.value
    result.value=(await request.post('/insights/'+mode.value,{text,region:region.value,ai:ai.value},{timeout:30000})).data
  } catch(e) { error.value=e.msg || '分析未完成，请检查网络和服务状态。' }
  finally { busy.value=false }
}
function download(){
  const r=result.value
  const body=['需求简报 · '+r.plan.period+' · '+(r.region||'全部区域'),
    (r.window.start||'最早记录')+' 至 '+r.window.end+' 创建，状态截至导出前查询时',r.summary,'',
    r.plan.dimension+' / 总数 / 已完成 / 当前逾期 / 团队介入',
    ...r.rows.map(v=>[v.name,v.total,v.completed,v.overdue,v.joined].join(' / '))]
  const a=document.createElement('a')
  a.href=URL.createObjectURL(new Blob(['\ufeff'+body.join('\n')],{type:'text/plain;charset=utf-8'}))
  a.download='需求简报-'+r.window.end+'.txt'
  a.click()
  setTimeout(()=>URL.revokeObjectURL(a.href),1000)
}
</script>
<style scoped>
.qm{max-width:1040px;margin:0 auto;padding:20px;color:#17344a}
header,.line,.examples,.case{display:flex;align-items:center;justify-content:space-between;gap:12px;flex-wrap:wrap}
h2,h3{margin:6px 0 14px}
p{font-size:14px;line-height:1.7;color:#52677a}
small{letter-spacing:2px;color:#067368;font-weight:700}
section{border:1px solid #dee7ec;background:white;border-radius:14px;padding:24px;margin-top:18px}
.line .el-input{flex:1;min-width:180px}
.examples{justify-content:flex-start;margin-top:16px;gap:8px}
.examples button{cursor:pointer;padding:7px 12px;border:0;background:#edf4fb;color:#255584;border-radius:6px}
.examples button:hover{background:#dcecff}
.summary{background:#e8f6f2;color:#135a54;line-height:1.8;padding:14px 18px;border-radius:8px}
.scroll{overflow:auto}
table{border-collapse:collapse;width:100%;min-width:520px;margin-top:18px}
th,td,.case{padding:14px 6px;border-bottom:1px solid #e7edf3;text-align:right;font-size:14px}
th:first-child,td:first-child{text-align:left}
td:nth-child(2){width:30%}
i{display:inline-block;height:9px;background:#22877c;border-radius:4px;margin-right:10px}
.risk{color:#b64315;font-weight:bold}
</style>
