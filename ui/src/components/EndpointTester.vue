<script lang="ts" setup>
import { computed, ref, watch } from "vue";
import { Toast, VButton, VModal } from "@halo-dev/components";
import {
  callPublicEndpoint,
  errorMessage,
  type PublicCallResult,
  type ShowEndpoint,
} from "@/api";
import { copyText } from "@/utils/clipboard";
import RiPlayLine from "~icons/ri/play-line";
import RiFileCopyLine from "~icons/ri/file-copy-line";

const props = defineProps<{
  visible: boolean;
  endpoint: ShowEndpoint | null;
}>();

const emit = defineEmits<{ "update:visible": [visible: boolean] }>();

const paramsText = ref("");
const running = ref(false);
const error = ref("");
const result = ref<PublicCallResult | null>(null);

function defaultParams(endpoint: ShowEndpoint | null): string {
  if (!endpoint) {
    return "";
  }
  const maxLimit = endpoint.spec.maxLimit ?? 100;
  if (endpoint.spec.mode === "aggregate") {
    const group = endpoint.spec.groups?.[0];
    const key = group?.key || group?.typeSlug;
    const limit = Math.max(1, Math.min(5, maxLimit, group?.limit ?? 100));
    return key ? `groups.${key}.limit=${limit}` : "";
  }
  const parts = [
    `limit=${Math.max(1, Math.min(20, maxLimit))}`,
    "offset=0",
  ];
  if (endpoint.spec.allowSort !== false) {
    parts.push(`sort=${endpoint.spec.defaultSort || "weight.asc"}`);
  }
  return parts.join("&");
}

watch(
  [() => props.visible, () => props.endpoint],
  ([visible, endpoint]) => {
    if (visible) {
      paramsText.value = defaultParams(endpoint);
      result.value = null;
      error.value = "";
    }
  },
  { immediate: true }
);

const pretty = computed(() => {
  if (!result.value) {
    return "";
  }
  // A redirect or permission failure can return HTML instead of JSON.
  return typeof result.value.data === "string"
    ? result.value.data
    : JSON.stringify(result.value.data, null, 2);
});

const cacheControl = computed(
  () => result.value?.headers["cache-control"] || "—"
);

const sizeText = computed(() => {
  if (!pretty.value) {
    return "—";
  }
  const bytes = new Blob([pretty.value]).size;
  return bytes < 1024 ? `${bytes} B` : `${(bytes / 1024).toFixed(1)} KB`;
});

function parseParams(raw: string): Record<string, string> {
  const params: Record<string, string> = {};
  raw
    .split("&")
    .map((pair) => pair.trim())
    .filter((pair) => pair.length > 0)
    .forEach((pair) => {
      const index = pair.indexOf("=");
      const key = index >= 0 ? pair.slice(0, index) : pair;
      const value = index >= 0 ? pair.slice(index + 1) : "";
      if (key) {
        params[decodeURIComponent(key)] = decodeURIComponent(value);
      }
    });
  return params;
}

async function send() {
  if (!props.endpoint || running.value) {
    return;
  }
  running.value = true;
  error.value = "";
  try {
    result.value = await callPublicEndpoint(
      props.endpoint.spec.path,
      parseParams(paramsText.value)
    );
  } catch (e) {
    error.value = errorMessage(e);
    result.value = null;
  } finally {
    running.value = false;
  }
}

async function copyResponse() {
  if (!pretty.value) {
    return;
  }
  const ok = await copyText(pretty.value);
  if (ok) {
    Toast.success("响应已复制");
  } else {
    Toast.error("复制失败，请手动选择");
  }
}

function close() {
  emit("update:visible", false);
}
</script>

<template>
  <VModal
    v-if="visible && endpoint"
    :title="`试调 · ${endpoint.spec.path}`"
    :width="920"
    @close="close"
  >
    <div class="sd-tester">
      <div class="sd-tester__left">
        <div class="sd-tester__label">请求</div>
        <div class="sd-url-box" style="margin: 0">
          <div class="sd-url-box__row">
            <span class="sd-chip sd-chip--mint">GET</span>
            <code>/apis/api.show-data.halo.run/v1alpha1/showData/{{ endpoint.spec.path }}</code>
          </div>
        </div>

        <div class="sd-tester__label">查询参数</div>
        <textarea
          v-model="paramsText"
          class="sd-textarea sd-mono"
          rows="5"
          placeholder="limit=20&offset=0&sort=weight.asc"
        ></textarea>
        <div class="sd-help">
          用 <span class="sd-mono">&amp;</span> 分隔；aggregate 用
          <span class="sd-mono">groups.&lt;key&gt;.limit=5</span>。未知参数会被忽略。
        </div>

        <div style="margin-top: 14px">
          <VButton type="primary" size="sm" :loading="running" @click="send">
            <template #icon><RiPlayLine /></template>
            发送请求
          </VButton>
        </div>
      </div>

      <div class="sd-tester__right">
        <div v-if="error" class="sd-empty" style="padding: 24px 0">{{ error }}</div>
        <template v-else-if="result">
          <div class="sd-metrics">
            <span
              class="sd-status-ok"
              :class="{ 'sd-status-error': result.status >= 400 }"
            >
              {{ result.status }} {{ result.statusText }}
            </span>
            <span class="sd-metric"><b>{{ result.durationMs }}</b> ms</span>
            <span class="sd-metric"><b>{{ sizeText }}</b></span>
            <span class="sd-metric">Cache-Control <b>{{ cacheControl }}</b></span>
          </div>
          <pre class="sd-json">{{ pretty }}</pre>
          <div class="sd-row-gap" style="justify-content: flex-end; margin-top: 10px">
            <VButton size="sm" @click="copyResponse">
              <template #icon><RiFileCopyLine /></template>
              复制响应
            </VButton>
          </div>
        </template>
        <div v-else class="sd-empty" style="padding: 40px 0">
          点击「发送请求」查看响应
        </div>
      </div>
    </div>

    <template #footer>
      <div class="sd-row-gap" style="justify-content: flex-end; width: 100%">
        <span class="sd-hint" style="margin-right: auto">
          以匿名身份直接请求公开接口，不携带登录态
        </span>
        <VButton size="sm" @click="close">关闭</VButton>
      </div>
    </template>
  </VModal>
</template>