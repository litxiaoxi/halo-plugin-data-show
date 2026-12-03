<script lang="ts" setup>
import { computed, onMounted, reactive, ref } from "vue";
import {
  Dialog,
  Toast,
  VButton,
  VEmpty,
  VLoading,
  VModal,
  VSwitch,
} from "@halo-dev/components";
import {
  createEndpoint,
  deleteEndpoint,
  endpointMetadataName,
  errorMessage,
  listEndpoints,
  newEndpoint,
  updateEndpoint,
  type GroupDef,
  type ShowEndpoint,
} from "@/api";
import { useShowDataTypes } from "@/composables/useShowDataTypes";
import EndpointTester from "./EndpointTester.vue";
import { copyText } from "@/utils/clipboard";
import RiAddLine from "~icons/ri/add-line";
import RiPlayLine from "~icons/ri/play-line";
import RiEditLine from "~icons/ri/edit-line";
import RiDeleteBinLine from "~icons/ri/delete-bin-line";
import RiFileCopyLine from "~icons/ri/file-copy-line";

const { types, ensure } = useShowDataTypes();

const RESERVED_GROUP_KEYS = new Set([
  "path",
  "mode",
  "query",
  "type",
  "total",
  "items",
]);

const endpoints = ref<ShowEndpoint[]>([]);
const loading = ref(false);
const error = ref("");
const selectedName = ref("");
const testerVisible = ref(false);
let loadSeq = 0;

const selectedEndpoint = computed(() =>
  endpoints.value.find((endpoint) => endpoint.metadata.name === selectedName.value)
);

function publicUrl(endpoint: ShowEndpoint): string {
  return `/apis/api.show-data.halo.run/v1alpha1/showData/${endpoint.spec.path}`;
}

/** Short logical route used in compact list rows. */
function shortRoute(endpoint: ShowEndpoint): string {
  return `/showData/${endpoint.spec.path}`;
}

function typeLabel(slug?: string): string {
  if (!slug) {
    return "—";
  }
  return types.value.find((type) => type.spec.slug === slug)?.spec.displayName ?? slug;
}

function groupSummary(endpoint: ShowEndpoint): string {
  if (endpoint.spec.mode !== "aggregate") {
    return typeLabel(endpoint.spec.typeSlug);
  }
  return (endpoint.spec.groups ?? [])
    .map((group) => group.key || group.typeSlug)
    .join(" + ") || "—";
}

/** Aggregate sort is per group; the endpoint default is only a fallback. */
function groupSortSummary(endpoint: ShowEndpoint): string {
  const groups = endpoint.spec.groups ?? [];
  if (groups.length === 0) {
    return "—";
  }
  return groups
    .map(
      (group) =>
        `${group.key || group.typeSlug}: ${
          group.defaultSort || endpoint.spec.defaultSort || "weight.asc"
        }`
    )
    .join(" · ");
}

function fieldsSummary(endpoint: ShowEndpoint): string {
  if (endpoint.spec.mode === "aggregate") {
    const groups = endpoint.spec.groups ?? [];
    if (groups.length === 0) {
      return "—";
    }
    return groups
      .map((group) => {
        const fields = group.fields ?? [];
        return `${group.key || group.typeSlug}: ${
          fields.length > 0 ? fields.join(", ") : "全部字段"
        }`;
      })
      .join("；");
  }
  const fields = endpoint.spec.fields ?? [];
  return fields.length > 0 ? fields.join(", ") : "全部当前字段";
}

function clampLimit(value: unknown, fallback = 100): number {
  const parsed = Math.trunc(Number(value));
  if (!Number.isFinite(parsed) || parsed <= 0) {
    return fallback;
  }
  return Math.min(200, parsed);
}

const selectedLimit = computed(
  () => selectedEndpoint.value?.spec.maxLimit ?? 100
);
const selectedSort = computed(
  () => selectedEndpoint.value?.spec.defaultSort || "weight.asc"
);

async function load() {
  const seq = ++loadSeq;
  loading.value = true;
  error.value = "";
  try {
    await ensure();
    const items = await listEndpoints();
    if (seq !== loadSeq) {
      return;
    }
    endpoints.value = items.sort((left, right) =>
      (left.metadata.creationTimestamp ?? "").localeCompare(
        right.metadata.creationTimestamp ?? ""
      )
    );
    if (
      !endpoints.value.some(
        (endpoint) => endpoint.metadata.name === selectedName.value
      )
    ) {
      selectedName.value = endpoints.value[0]?.metadata.name ?? "";
    }
  } catch (e) {
    if (seq === loadSeq) {
      error.value = errorMessage(e);
    }
  } finally {
    if (seq === loadSeq) {
      loading.value = false;
    }
  }
}

onMounted(load);

async function copyUrl(endpoint: ShowEndpoint) {
  const ok = await copyText(publicUrl(endpoint));
  if (ok) {
    Toast.success("调用地址已复制");
  } else {
    Toast.error("复制失败，请手动选择");
  }
}

async function toggleEnabled(endpoint: ShowEndpoint, value: boolean) {
  try {
    const next: ShowEndpoint = JSON.parse(JSON.stringify(endpoint));
    next.spec.enabled = value;
    const saved = await updateEndpoint(next);
    Toast.success(value ? "接口已启用" : "接口已停用");
    const index = endpoints.value.findIndex(
      (item) => item.metadata.name === endpoint.metadata.name
    );
    if (index >= 0) {
      endpoints.value[index] = saved;
    }
  } catch (e) {
    Toast.error(errorMessage(e));
  }
}

function removeEndpoint(endpoint: ShowEndpoint) {
  Dialog.warning({
    title: "删除接口",
    description: `确认删除「${endpoint.spec.path}」？删除后该地址会立即 404。`,
    confirmText: "删除",
    cancelText: "取消",
    confirmType: "danger",
    onConfirm: async () => {
      try {
        await deleteEndpoint(endpoint.metadata.name);
        Toast.success("接口已删除");
        // Do not reload immediately: Halo's list index may still return the
        // deleted endpoint for a moment. The 204 is authoritative.
        endpoints.value = endpoints.value.filter(
          (item) => item.metadata.name !== endpoint.metadata.name
        );
        selectedName.value = endpoints.value[0]?.metadata.name ?? "";
        testerVisible.value = false;
      } catch (e) {
        Toast.error(errorMessage(e));
      }
    },
  });
}

/* ---------------------------- edit modal ----------------------------- */

interface GroupForm {
  key: string;
  typeSlug: string;
  limit: number;
  defaultSort: string;
  fieldsText: string;
}

const modalVisible = ref(false);
const editing = ref<ShowEndpoint | null>(null);
const saving = ref(false);

const form = reactive({
  path: "",
  mode: "single",
  description: "",
  maxLimit: 100,
  allowSort: true,
  defaultSort: "weight.asc",
  typeSlug: "",
  fieldsText: "",
  groups: [] as GroupForm[],
});

function resetForm() {
  form.path = "";
  form.mode = "single";
  form.description = "";
  form.maxLimit = 100;
  form.allowSort = true;
  form.defaultSort = "weight.asc";
  form.typeSlug = types.value[0]?.spec.slug ?? "";
  form.fieldsText = "";
  form.groups = [];
}

function openCreate() {
  editing.value = null;
  resetForm();
  modalVisible.value = true;
}

function openEdit(endpoint: ShowEndpoint) {
  editing.value = endpoint;
  form.path = endpoint.spec.path;
  form.mode = endpoint.spec.mode === "aggregate" ? "aggregate" : "single";
  form.description = endpoint.spec.description ?? "";
  form.maxLimit = endpoint.spec.maxLimit ?? 100;
  form.allowSort = endpoint.spec.allowSort !== false;
  form.defaultSort = endpoint.spec.defaultSort ?? "weight.asc";
  form.typeSlug = endpoint.spec.typeSlug ?? types.value[0]?.spec.slug ?? "";
  form.fieldsText = (endpoint.spec.fields ?? []).join(", ");
  form.groups = (endpoint.spec.groups ?? []).map((group, index) => ({
    // Older aggregate endpoints may omit key (it falls back to typeSlug on the
    // server); show a usable key in the editor instead of an empty input.
    key: group.key || group.typeSlug || `group${index + 1}`,
    typeSlug: group.typeSlug,
    limit: group.limit ?? 100,
    defaultSort: group.defaultSort ?? "weight.asc",
    fieldsText: (group.fields ?? []).join(", "),
  }));
  modalVisible.value = true;
}

function onModeChange() {
  if (form.mode === "aggregate" && form.groups.length === 0) {
    addGroup();
  }
  if (form.mode === "single" && !form.typeSlug) {
    form.typeSlug = types.value[0]?.spec.slug ?? "";
  }
}

function addGroup() {
  if (form.groups.length >= 6) {
    return;
  }
  form.groups.push({
    key: `group${form.groups.length + 1}`,
    typeSlug: types.value[0]?.spec.slug ?? "",
    limit: 100,
    defaultSort: "weight.asc",
    fieldsText: "",
  });
}

function removeGroup(index: number) {
  form.groups.splice(index, 1);
}

function parseFields(raw: string): string[] {
  return Array.from(
    new Set(
      raw
        .split(/[,\s]+/)
        .map((item) => item.trim())
        .filter((item) => item.length > 0)
    )
  );
}

function validateFields(
  fieldsText: string,
  typeSlug: string,
  label: string
): string | null {
  const type = types.value.find((item) => item.spec.slug === typeSlug);
  if (!type) {
    return `${label}：类型不存在`;
  }
  const allowed = new Set((type.spec.fields ?? []).map((field) => field.key));
  for (const field of parseFields(fieldsText)) {
    if (field.startsWith("extras.")) {
      continue;
    }
    if (!allowed.has(field)) {
      return `${label}：返回字段「${field}」不属于「${type.spec.displayName}」`;
    }
  }
  return null;
}

function validate(): string | null {
  const path = form.path.trim();
  if (!/^[a-zA-Z][a-zA-Z0-9-]*$/.test(path)) {
    return "路径需以字母开头，只含字母、数字和短横线";
  }
  if (path.length > 40) {
    return "路径最多 40 个字符";
  }
  if (form.mode === "single") {
    if (!form.typeSlug) {
      return "请选择返回类型";
    }
    const fieldError = validateFields(form.fieldsText, form.typeSlug, "返回字段");
    if (fieldError) {
      return fieldError;
    }
  }
  if (form.mode === "aggregate") {
    if (form.groups.length === 0) {
      return "聚合模式至少需要一个分组";
    }
    if (form.groups.length > 6) {
      return "聚合模式最多 6 个分组";
    }
    const keys = new Set<string>();
    for (const group of form.groups) {
      if (!/^[a-z][a-zA-Z0-9]*$/.test(group.key)) {
        return `分组 key「${group.key}」不合法：小写字母开头，只含字母和数字`;
      }
      if (group.key.length > 30) {
        return `分组 key「${group.key}」最多 30 个字符`;
      }
      if (RESERVED_GROUP_KEYS.has(group.key)) {
        return `分组 key「${group.key}」是保留字`;
      }
      if (keys.has(group.key)) {
        return `分组 key「${group.key}」重复`;
      }
      keys.add(group.key);
      if (!group.typeSlug) {
        return `分组「${group.key}」缺少类型`;
      }
      const fieldError = validateFields(
        group.fieldsText,
        group.typeSlug,
        `分组「${group.key}」`
      );
      if (fieldError) {
        return fieldError;
      }
    }
  }
  return null;
}

async function save() {
  if (saving.value) {
    return;
  }
  form.path = form.path.trim();
  form.description = form.description.trim();
  form.groups.forEach((group) => {
    group.key = group.key.trim();
  });
  const message = validate();
  if (message) {
    Toast.warning(message);
    return;
  }
  saving.value = true;
  try {
    const path = form.path.trim();
    const lowerPath = path.toLowerCase();
    if (
      endpoints.value.some(
        (endpoint) =>
          endpoint.spec.path.toLowerCase() === lowerPath &&
          endpoint.metadata.name !== editing.value?.metadata.name
      )
    ) {
      Toast.warning("路径已存在，请换一个");
      return;
    }
    const next: ShowEndpoint = editing.value
      ? (JSON.parse(JSON.stringify(editing.value)) as ShowEndpoint)
      : newEndpoint(path);
    if (editing.value) {
      next.metadata.name = editing.value.metadata.name;
    } else {
      // A path can be freed by renaming another endpoint; its old metadata.name
      // may still be occupied.
      const baseName = endpointMetadataName(path);
      const usedNames = new Set(
        endpoints.value.map((endpoint) => endpoint.metadata.name)
      );
      let name = baseName;
      let suffix = 2;
      while (usedNames.has(name)) {
        name = `${baseName}-${suffix}`;
        suffix += 1;
      }
      next.metadata.name = name;
    }
    next.spec = {
      path,
      mode: form.mode,
      description: form.description,
      maxLimit: clampLimit(form.maxLimit),
      allowSort: form.allowSort,
      defaultSort: form.defaultSort,
      enabled: editing.value?.spec.enabled !== false,
    };
    if (form.mode === "aggregate") {
      next.spec.typeSlug = undefined;
      next.spec.fields = undefined;
      next.spec.groups = form.groups.map((group) => {
        const fields = parseFields(group.fieldsText);
        const item: GroupDef = {
          key: group.key,
          typeSlug: group.typeSlug,
          limit: clampLimit(group.limit),
          defaultSort: group.defaultSort,
        };
        if (fields.length > 0) {
          item.fields = fields;
        }
        return item;
      });
    } else {
      next.spec.typeSlug = form.typeSlug;
      next.spec.groups = undefined;
      const fields = parseFields(form.fieldsText);
      next.spec.fields = fields.length > 0 ? fields : undefined;
    }

    if (editing.value) {
      await updateEndpoint(next);
      Toast.success("接口已更新");
    } else {
      await createEndpoint(next);
      Toast.success("接口已创建");
    }
    modalVisible.value = false;
    selectedName.value = next.metadata.name;
    await load();
  } catch (e) {
    Toast.error(errorMessage(e));
  } finally {
    saving.value = false;
  }
}
</script>

<template>
  <div class="sd-toolbar" style="padding: 0; border: 0">
    <div>
      <div class="sd-card__title">接口</div>
      <div class="sd-help">一个固定路由承载无限个逻辑接口；改配置即生效。</div>
    </div>
    <div class="sd-toolbar__spacer"></div>
    <VButton size="sm" type="primary" @click="openCreate">
      <template #icon><RiAddLine /></template>
      新建接口
    </VButton>
  </div>

  <div v-if="loading && endpoints.length === 0" class="sd-card sd-empty">
    <VLoading />
  </div>
  <div v-else-if="error && endpoints.length === 0" class="sd-card sd-empty">
    {{ error }}
    <div style="margin-top: 10px">
      <VButton size="sm" @click="load">重试</VButton>
    </div>
  </div>
  <VEmpty
    v-else-if="endpoints.length === 0"
    title="还没有接口"
    message="新建一个接口，选择类型后即可被前台匿名访问。"
  >
    <template #actions>
      <VButton type="primary" @click="openCreate">新建接口</VButton>
    </template>
  </VEmpty>

  <div v-else class="sd-split sd-split--endpoints">
    <div class="sd-card">
      <div class="sd-card__head">
        <div class="sd-card__title">
          接口列表 <span class="sd-card__sub">{{ endpoints.length }} 个</span>
        </div>
        <span class="sd-chip sd-chip--muted">匿名只读</span>
      </div>

      <div
        v-for="endpoint in endpoints"
        :key="endpoint.metadata.name"
        class="sd-endpoint-row"
        :class="{ active: endpoint.metadata.name === selectedName }"
        @click="selectedName = endpoint.metadata.name"
      >
        <div class="sd-endpoint-row__main">
          <div class="sd-endpoint-path">{{ endpoint.spec.path }}</div>
          <div class="sd-endpoint-url sd-mono" :title="publicUrl(endpoint)">
            {{ shortRoute(endpoint) }}
          </div>
        </div>
        <div class="sd-endpoint-row__mode">
          <span
            class="sd-chip"
            :class="endpoint.spec.mode === 'aggregate' ? 'sd-chip--navy' : 'sd-chip--mint'"
          >
            {{ endpoint.spec.mode === "aggregate" ? "aggregate" : "single" }}
          </span>
          <div class="sd-endpoint-meta">{{ groupSummary(endpoint) }}</div>
        </div>
        <div class="sd-endpoint-row__meta">
          <span
            v-if="endpoint.spec.mode === 'aggregate'"
            class="sd-chip sd-chip--muted"
            :title="groupSortSummary(endpoint)"
          >
            分组排序
          </span>
          <span v-else class="sd-chip sd-chip--muted">
            {{ endpoint.spec.defaultSort || "weight.asc" }}
          </span>
          <div class="sd-endpoint-meta">maxLimit {{ endpoint.spec.maxLimit ?? 100 }}</div>
        </div>
        <div class="sd-endpoint-row__switch" @click.stop>
          <VSwitch
            :model-value="endpoint.spec.enabled !== false"
            @update:model-value="toggleEnabled(endpoint, $event)"
          />
        </div>
      </div>

      <div class="sd-table__foot">
        <span class="sd-hint">匿名规则只放行 <span class="sd-mono">showData</span> 的 get</span>
        <span class="sd-chip sd-chip--muted">Cache-Control: max-age=0</span>
      </div>
    </div>

    <div v-if="selectedEndpoint" class="sd-card sd-detail">
      <div class="sd-detail__head">
        <div>
          <div class="sd-detail__title">
            {{ selectedEndpoint.spec.path }}
            <span
              class="sd-chip"
              :class="selectedEndpoint.spec.mode === 'aggregate' ? 'sd-chip--navy' : 'sd-chip--mint'"
            >
              {{ selectedEndpoint.spec.mode === "aggregate" ? "aggregate" : "single" }}
            </span>
          </div>
          <div class="sd-detail__desc">
            {{ selectedEndpoint.spec.description || "未填写接口说明" }}
          </div>
        </div>
        <VSwitch
          :model-value="selectedEndpoint.spec.enabled !== false"
          @update:model-value="toggleEnabled(selectedEndpoint, $event)"
        />
      </div>

      <div class="sd-config-grid">
        <div>
          <div class="sd-config-key">模式</div>
          <div class="sd-config-value">{{ selectedEndpoint.spec.mode === "aggregate" ? "aggregate" : "single" }}</div>
        </div>
        <div>
          <div class="sd-config-key">{{ selectedEndpoint.spec.mode === "aggregate" ? "分组" : "类型" }}</div>
          <div class="sd-config-value">{{ groupSummary(selectedEndpoint) }}</div>
        </div>
        <div v-if="selectedEndpoint.spec.mode === 'aggregate'">
          <div class="sd-config-key">分组排序</div>
          <div class="sd-config-value sd-mono">{{ groupSortSummary(selectedEndpoint) }}</div>
        </div>
        <div v-else>
          <div class="sd-config-key">默认排序</div>
          <div class="sd-config-value sd-mono">{{ selectedEndpoint.spec.defaultSort || "weight.asc" }}</div>
        </div>
        <div>
          <div class="sd-config-key">最大条数</div>
          <div class="sd-config-value">{{ selectedEndpoint.spec.maxLimit ?? 100 }} <span class="sd-chip sd-chip--muted">硬顶 200</span></div>
        </div>
        <div v-if="selectedEndpoint.spec.mode !== 'aggregate'">
          <div class="sd-config-key">排序参数</div>
          <div class="sd-config-value">{{ selectedEndpoint.spec.allowSort === false ? "关闭" : "开放" }} <span class="sd-chip sd-chip--muted">仅 weight</span></div>
        </div>
        <div>
          <div class="sd-config-key">返回字段</div>
          <div class="sd-config-value">{{ fieldsSummary(selectedEndpoint) }}</div>
        </div>
      </div>

      <div class="sd-url-box">
        <div class="sd-url-box__label">调用地址</div>
        <div class="sd-url-box__row">
          <span class="sd-chip sd-chip--mint">GET</span>
          <code class="sd-mono">{{ publicUrl(selectedEndpoint) }}</code>
          <VButton size="sm" title="复制调用地址" @click="copyUrl(selectedEndpoint)">
            <template #icon><RiFileCopyLine /></template>
          </VButton>
        </div>
      </div>

      <div class="sd-params">
        <template v-if="selectedEndpoint.spec.mode === 'aggregate'">
          <div
            v-for="group in selectedEndpoint.spec.groups ?? []"
            :key="group.key"
            class="sd-params__row"
          >
            <span class="sd-params__key">groups.{{ group.key }}.limit</span>
            <span>{{ group.limit ?? 100 }}</span>
            <span class="sd-chip sd-chip--muted">{{ typeLabel(group.typeSlug) }}</span>
          </div>
        </template>
        <template v-else>
          <div class="sd-params__row">
            <span class="sd-params__key">limit</span><span>{{ selectedLimit }}</span>
            <span class="sd-chip sd-chip--muted">默认</span>
          </div>
          <div class="sd-params__row">
            <span class="sd-params__key">offset</span><span>0</span>
            <span class="sd-chip sd-chip--muted">默认 0</span>
          </div>
          <div
            v-if="selectedEndpoint.spec.allowSort !== false"
            class="sd-params__row"
          >
            <span class="sd-params__key">sort</span><span>{{ selectedSort }}</span>
            <span class="sd-chip sd-chip--muted">仅 weight</span>
          </div>
          <div v-else class="sd-params__row">
            <span class="sd-params__key">sort</span><span>关闭</span>
            <span class="sd-chip sd-chip--muted">allowSort=false</span>
          </div>
        </template>
      </div>

      <div class="sd-detail__actions">
        <VButton type="primary" size="sm" @click="testerVisible = true">
          <template #icon><RiPlayLine /></template>
          试调
        </VButton>
        <VButton size="sm" @click="openEdit(selectedEndpoint)">
          <template #icon><RiEditLine /></template>
          编辑配置
        </VButton>
        <VButton
          size="sm"
          class="sd-danger-btn"
          style="margin-left: auto"
          @click="removeEndpoint(selectedEndpoint)"
        >
          <template #icon><RiDeleteBinLine /></template>
          删除接口
        </VButton>
      </div>
    </div>
  </div>

  <VModal
    v-if="modalVisible"
    :title="editing ? '编辑接口' : '新建接口'"
    :width="760"
    @close="modalVisible = false"
  >
    <div class="sd-form-grid">
      <div class="sd-form-item">
        <label>路径 <span class="sd-required">*</span></label>
        <input
          v-model="form.path"
          class="sd-input sd-mono"
          maxlength="40"
          placeholder="showVideos"
        />
        <div class="sd-help">最终地址：/showData/{{ form.path || "…" }}</div>
      </div>
      <div class="sd-form-item">
        <label>模式</label>
        <select v-model="form.mode" class="sd-select" @change="onModeChange">
          <option value="single">single（单类型）</option>
          <option value="aggregate">aggregate（聚合多类型）</option>
        </select>
      </div>
      <div class="sd-form-item span-2">
        <label>说明</label>
        <input
          v-model="form.description"
          class="sd-input"
          maxlength="200"
          placeholder="接口用途，可留空"
        />
      </div>

      <template v-if="form.mode === 'single'">
        <div class="sd-form-item">
          <label>返回类型 <span class="sd-required">*</span></label>
          <select v-model="form.typeSlug" class="sd-select">
            <option value="">请选择</option>
            <option v-for="type in types" :key="type.spec.slug" :value="type.spec.slug">
              {{ type.spec.displayName }}（{{ type.spec.slug }}）
              {{ type.spec.enabled === false ? " · 已停用" : "" }}
            </option>
          </select>
        </div>
        <div class="sd-form-item">
          <label>返回字段</label>
          <input
            v-model="form.fieldsText"
            class="sd-input sd-mono"
            maxlength="1000"
            placeholder="留空 = 全部；多个用逗号分隔"
          />
        </div>
      </template>

      <template v-else>
        <div class="sd-form-item span-2">
          <label>分组 <span class="sd-required">*</span></label>
          <div class="sd-group-head">
            <span>分组 key</span>
            <span>类型</span>
            <span>默认返回条数</span>
            <span>默认排序方式</span>
            <span>返回字段</span>
            <span>操作</span>
          </div>
          <div v-for="(group, index) in form.groups" :key="index" class="sd-group-row">
            <input
              v-model="group.key"
              class="sd-input sd-mono"
              maxlength="30"
              placeholder="key，如 movies"
            />
            <select v-model="group.typeSlug" class="sd-select">
              <option value="">类型</option>
              <option v-for="type in types" :key="type.spec.slug" :value="type.spec.slug">
                {{ type.spec.displayName }}
                {{ type.spec.enabled === false ? " · 已停用" : "" }}
              </option>
            </select>
            <input
              v-model.number="group.limit"
              class="sd-input"
              type="number"
              min="1"
              max="200"
              step="1"
              placeholder="100"
            />
            <select v-model="group.defaultSort" class="sd-select">
              <option value="weight.asc">weight.asc</option>
              <option value="weight.desc">weight.desc</option>
            </select>
            <input
              v-model="group.fieldsText"
              class="sd-input sd-mono"
              maxlength="1000"
              placeholder="返回字段，留空=全部"
            />
            <VButton size="sm" class="sd-danger-btn" @click="removeGroup(index)">
              删除
            </VButton>
          </div>
          <VButton size="sm" :disabled="form.groups.length >= 6" @click="addGroup">
            + 添加分组
          </VButton>
          <div class="sd-help">
            排序按分组独立生效；接口级默认排序与 sort 参数只作用于 single 模式。
          </div>
        </div>
      </template>

      <div class="sd-form-item">
        <label>最大条数</label>
        <input
          v-model.number="form.maxLimit"
          class="sd-input"
          type="number"
          min="1"
          max="200"
          step="1"
          placeholder="100"
        />
        <div class="sd-help">默认 100，硬顶 200</div>
      </div>

      <template v-if="form.mode === 'single'">
        <div class="sd-form-item">
          <label>默认排序</label>
          <select v-model="form.defaultSort" class="sd-select">
            <option value="weight.asc">weight.asc</option>
            <option value="weight.desc">weight.desc</option>
          </select>
        </div>

        <div class="sd-system-row">
          <div class="sd-system-row__left">
            开放 <span class="sd-mono">sort</span> 参数
            <span class="sd-system-row__muted">仅 weight</span>
          </div>
          <VSwitch v-model="form.allowSort" />
        </div>
      </template>
    </div>

    <template #footer>
      <div class="sd-row-gap" style="justify-content: flex-end; width: 100%">
        <VButton size="sm" @click="modalVisible = false">取消</VButton>
        <VButton size="sm" type="primary" :loading="saving" @click="save">保存</VButton>
      </div>
    </template>
  </VModal>

  <EndpointTester
    :visible="testerVisible"
    :endpoint="selectedEndpoint ?? null"
    @update:visible="testerVisible = $event"
  />
</template>

<style scoped>
.sd-group-head,
.sd-group-row {
  display: grid;
  /* Fixed last track: an auto column resolves to 0 in the header and to the
     delete-button width in each row, which shifts every fr column above. */
  grid-template-columns: minmax(0, 1fr) minmax(0, 1.2fr) 80px 120px minmax(0, 1.2fr) 56px;
  gap: 8px;
}

.sd-group-head {
  margin-bottom: 5px;
  font-size: 10.5px;
  font-weight: 600;
  letter-spacing: 0.04em;
  color: var(--sd-text-muted);
}

.sd-group-row {
  margin-bottom: 8px;
}

@media (max-width: 760px) {
  .sd-group-head {
    display: none;
  }

  .sd-group-row {
    grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
    padding: 10px;
    border: 1px dashed var(--sd-border);
    border-radius: var(--sd-radius);
  }

  .sd-group-row > :nth-child(5),
  .sd-group-row > :nth-child(6) {
    grid-column: 1 / -1;
  }

  .sd-group-row > :nth-child(6) {
    justify-self: end;
  }
}
</style>