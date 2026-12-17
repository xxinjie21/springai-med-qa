/**
 * 把界面设置存进 localStorage：API Key 与本次问诊的租户/科室/患者坐标。
 *
 * 这三项不是秘密，但它们决定会话列表和轨迹查询的范围，刷新后保留可以少输一次。
 * 只是浏览器本地存储，不会随构建产物发布。
 */
const SETTINGS_KEY = 'med-qa.settings'

const EMPTY_SETTINGS = {
  apiKey: '',
  tenantId: '',
  deptId: '',
  patientId: ''
}

export function loadSettings() {
  try {
    const raw = localStorage.getItem(SETTINGS_KEY)
    if (!raw) {
      return { ...EMPTY_SETTINGS }
    }
    const parsed = JSON.parse(raw)
    // 只接受字符串，旧版本或手改过的数据不会把数字带进 v-model 与 trim()。
    return {
      apiKey: typeof parsed.apiKey === 'string' ? parsed.apiKey : '',
      tenantId: typeof parsed.tenantId === 'string' ? parsed.tenantId : '',
      deptId: typeof parsed.deptId === 'string' ? parsed.deptId : '',
      patientId: typeof parsed.patientId === 'string' ? parsed.patientId : ''
    }
  } catch {
    // 损坏的本地数据不应让页面打不开，退回空设置即可。
    return { ...EMPTY_SETTINGS }
  }
}

export function saveSettings(settings) {
  try {
    localStorage.setItem(SETTINGS_KEY, JSON.stringify(settings))
  } catch {
    // 隐私模式或配额耗尽时忽略：设置只是便利，不影响本次会话使用。
  }
}
