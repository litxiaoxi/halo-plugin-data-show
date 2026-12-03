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
  countRecords,
  createGroup,
  createType,
  deleteGroup,
  deleteType,
  errorMessage,
  listEndpoints,
  newGroup,
  newType,
  updateGroup,
  updateType,
  type ShowGroup,
  type ShowType,
} from "@/api";
import { useShowDataTypes } from "@/composables/useShowDataTypes";
import {
  compareGroupNames,
  useShowDataGroups,
} from "@/composables/useShowDataGroups";
import FieldEditor from "./FieldEditor.vue";
import RiAddLine from "~icons/ri/add-line";
import RiDatabase2Line from "~icons/ri/database-2-line";

const { types, loading, error, refresh } = useShowDataTypes();
const { groups, refresh: refreshGroups } = useShowDataGroups();

const selectedSlug = ref("");
const recordCounts = ref<Record<string, number>>({});
const endpointCounts = ref<Record<string, number>>({});
const referenceCounts = ref<Record<string, number>>({});

const selectedType = computed(() =>
  types.value.find((type) => type.spec.slug === selectedSlug.value)
);

interface TypeGroup {
  name: string;
  types: ShowType[];
}

/** Managed groups follow their order; unmanaged names after them, ungrouped last. */
function groupTypes(items: ShowType[]): TypeGroup[] {
  const buckets = new Map<string, ShowType[]>();
  for (const type of items) {
    const name = (type.spec.group ?? "").trim();
    const bucket = buckets.get(name);
    if (bucket) {
      bucket.push(type);
    } else {
      buckets.set(name, [type]);
    }
  }
  return [...buckets.entries()]
    .sort(([left], [right]) => compareGroupNames(left, right, groups.value))
    .map(([name, groupItems]) => ({ name, types: groupItems }));
}

const groupedTypes = computed(() => groupTypes(types.value));
const hasGroups = computed(() =>
  groupedTypes.value.some((group) => group.name !== "")
);
function groupTypeCount(name: string): number {
  return types.value.filter(
    (type) => (type.spec.group ?? "").trim() === name
  ).length;
}

async function loadCounts() {
  const nextRecords: Record<string, number> = {};
  const nextEndpoints: Record<string, Set<string>> = {};
  const nextReferences: Record<string, number> = {};

  await Promise.all(
    types.value.map(async (type) => {
      try {
        nextRecords[type.spec.slug] = await countRecords(type.spec.slug);
      } catch {
        nextRecords[type.spec.slug] = 0;
      }
    })
  );

  const markEndpoint = (typeSlug: string | undefined, endpointName: string) => {
    if (!typeSlug) {
      return;
    }
    (nextEndpoints[typeSlug] ??= new Set()).add(endpointName);
  };

  try {
    const endpoints = await listEndpoints();
    for (const endpoint of endpoints) {
      markEndpoint(endpoint.spec.typeSlug, endpoint.metadata.name);
      for (const group of endpoint.spec.groups ?? []) {
        markEndpoint(group.typeSlug, endpoint.metadata.name);
      }
    }
  } catch {
    // Counts are informational; a failed endpoint read must not hide the editor.
  }

  for (const type of types.value) {
    for (const field of type.spec.fields ?? []) {
      // Self references do not block deletion server-side (ReferenceService
      // excludes the type itself), so the console must not count them either.
      if (
        field.type === "reference" &&
        field.refTypeSlug &&
        field.refTypeSlug !== type.spec.slug
      ) {
        nextReferences[field.refTypeSlug] =
          (nextReferences[field.refTypeSlug] ?? 0) + 1;
      }
    }
  }

  recordCounts.value = nextRecords;
  endpointCounts.value = Object.fromEntries(
    Object.entries(nextEndpoints).map(([slug, names]) => [slug, names.size])
  );
  referenceCounts.value = nextReferences;
}

async function bootstrap() {
  await Promise.all([refresh(), refreshGroups()]);
  if (!selectedSlug.value && types.value.length > 0) {
    selectedSlug.value = types.value[0]?.spec.slug ?? "";
  }
  if (!types.value.some((type) => type.spec.slug === selectedSlug.value)) {
    selectedSlug.value = types.value[0]?.spec.slug ?? "";
  }
  await loadCounts();
}

onMounted(bootstrap);

function selectType(type: ShowType) {
  selectedSlug.value = type.spec.slug;
}

/* ----------------------------- type modal ----------------------------- */

const typeModalVisible = ref(false);
const editingType = ref<ShowType | null>(null);
const savingType = ref(false);
/** The server allows a slug rename only while nothing references the old slug. */
const slugEditable = ref(true);
const typeForm = reactive({
  displayName: "",
  slug: "",
  description: "",
  group: "",
  enabled: true,
  /** Empty string means unlimited; kept as text so an empty input is null. */
  maxRecords: "",
});

/** True when an edited type carries a group name that no ShowGroup manages. */
const typeGroupMissing = computed(
  () =>
    Boolean(typeForm.group) &&
    !groups.value.some((group) => group.spec.displayName === typeForm.group)
);

function openCreateType() {
  editingType.value = null;
  slugEditable.value = true;
  typeForm.displayName = "";
  typeForm.slug = "";
  typeForm.description = "";
  typeForm.group = "";
  typeForm.enabled = true;
  typeForm.maxRecords = "";
  typeModalVisible.value = true;
}

function openEditType(type: ShowType) {
  editingType.value = type;
  const slug = type.spec.slug;
  slugEditable.value =
    (recordCounts.value[slug] ?? 0) === 0 &&
    (endpointCounts.value[slug] ?? 0) === 0 &&
    (referenceCounts.value[slug] ?? 0) === 0;
  typeForm.displayName = type.spec.displayName;
  typeForm.slug = slug;
  typeForm.description = type.spec.description ?? "";
  typeForm.group = type.spec.group ?? "";
  typeForm.enabled = type.spec.enabled !== false;
  typeForm.maxRecords =
    type.spec.maxRecords != null ? String(type.spec.maxRecords) : "";
  typeModalVisible.value = true;
}

async function saveType() {
  const displayName = typeForm.displayName.trim();
  const slug = typeForm.slug.trim();
  const description = typeForm.description.trim();
  const group = typeForm.group.trim();
  if (!displayName) {
    Toast.warning("请输入显示名");
    return;
  }
  if (displayName.length > 60) {
    Toast.warning("显示名最多 60 个字符");
    return;
  }
  if (description.length > 200) {
    Toast.warning("说明最多 200 个字符");
    return;
  }
  if (group.length > 40) {
    Toast.warning("分组最多 40 个字符");
    return;
  }
  if (slug.length > 32) {
    Toast.warning("slug 最多 32 个字符");
    return;
  }
  // Vue casts v-model to a number for `type="number"`, so never call trim() directly.
  const maxRecordsText = String(typeForm.maxRecords ?? "").trim();
  let maxRecords: number | null = null;
  if (maxRecordsText !== "") {
    if (!/^\d+$/.test(maxRecordsText)) {
      Toast.warning("最多条目数需为整数");
      return;
    }
    maxRecords = Number(maxRecordsText);
    if (maxRecords < 1 || maxRecords > 1000) {
      Toast.warning("最多条目数需在 1–1000 之间");
      return;
    }
  }
  if (!/^[a-z][a-z0-9-]*$/.test(slug)) {
    Toast.warning("slug 需以小写字母开头，只含小写字母、数字和短横线");
    return;
  }
  const slugChanged = Boolean(
    editingType.value && slug !== editingType.value.spec.slug
  );
  if (slugChanged && !slugEditable.value) {
    Toast.warning("该类型已有记录、接口或字段引用，无法修改 slug");
    return;
  }
  if (
    (!editingType.value || slugChanged) &&
    types.value.some(
      (type) =>
        type.spec.slug === slug &&
        type.metadata.name !== editingType.value?.metadata.name
    )
  ) {
    Toast.warning("slug 已存在");
    return;
  }

  savingType.value = true;
  try {
    if (editingType.value) {
      const next: ShowType = JSON.parse(JSON.stringify(editingType.value));
      next.spec.displayName = displayName;
      next.spec.description = description;
      next.spec.group = group || undefined;
      next.spec.enabled = typeForm.enabled;
      next.spec.maxRecords = maxRecords;
      next.spec.slug = slug;
      await updateType(next);
      Toast.success("类型已更新");
      selectedSlug.value = slug;
    } else {
      const next = newType(slug, displayName);
      next.spec.description = description;
      next.spec.group = group || undefined;
      next.spec.enabled = typeForm.enabled;
      next.spec.maxRecords = maxRecords;
      // A slug can be freed by renaming another type; its old metadata.name may
      // still be occupied. Pick a free internal name instead of failing create.
      const usedNames = new Set(types.value.map((type) => type.metadata.name));
      if (usedNames.has(next.metadata.name)) {
        let suffix = 2;
        while (usedNames.has(`${next.metadata.name}-${suffix}`)) {
          suffix += 1;
        }
        next.metadata.name = `${next.metadata.name}-${suffix}`;
      }
      await createType(next);
      Toast.success("类型已创建");
      selectedSlug.value = slug;
    }
    typeModalVisible.value = false;
    await refresh();
    await loadCounts();
  } catch (e) {
    Toast.error(errorMessage(e));
  } finally {
    savingType.value = false;
  }
}

async function onDeleteType() {
  const type = selectedType.value;
  if (!type) {
    return;
  }
  const records = recordCounts.value[type.spec.slug] ?? 0;
  const endpoints = endpointCounts.value[type.spec.slug] ?? 0;
  const refs = referenceCounts.value[type.spec.slug] ?? 0;
  if (records > 0 || endpoints > 0 || refs > 0) {
    Toast.warning(
      `无法删除：还有 ${records} 条数据 / ${endpoints} 个接口引用 / ${refs} 个字段引用`
    );
    return;
  }
  Dialog.warning({
    title: "删除类型",
    description: `确认删除「${type.spec.displayName}」？字段定义会一并删除；该类型当前没有记录、接口或字段引用。`,
    confirmText: "删除",
    cancelText: "取消",
    confirmType: "danger",
    onConfirm: async () => {
      try {
        await deleteType(type.metadata.name);
        Toast.success("类型已删除");
        // Halo's list index can lag behind a successful delete; remove the row
        // locally so the table reflects the 204 immediately.
        types.value = types.value.filter(
          (item) => item.metadata.name !== type.metadata.name
        );
        selectedSlug.value = types.value[0]?.spec.slug ?? "";
        await loadCounts();
      } catch (e) {
        Toast.error(errorMessage(e));
      }
    },
  });
}

async function onSaved() {
  await refresh();
  await loadCounts();
}

/* --------------------------- group management -------------------------- */

const groupModalVisible = ref(false);
const editingGroup = ref<ShowGroup | null>(null);
const savingGroup = ref(false);
const groupForm = reactive({
  displayName: "",
  description: "",
  /** Empty string means the default order (100). */
  order: "",
});

function resetGroupForm() {
  editingGroup.value = null;
  groupForm.displayName = "";
  groupForm.description = "";
  groupForm.order = "";
}

function openGroupManager() {
  resetGroupForm();
  groupModalVisible.value = true;
  void refreshGroups();
}

function editGroup(group: ShowGroup) {
  editingGroup.value = group;
  groupForm.displayName = group.spec.displayName;
  groupForm.description = group.spec.description ?? "";
  groupForm.order =
    group.spec.order != null ? String(group.spec.order) : "";
}

async function saveGroupForm() {
  const displayName = groupForm.displayName.trim();
  const description = groupForm.description.trim();
  if (!displayName) {
    Toast.warning("请输入分组名");
    return;
  }
  if (displayName.length > 40) {
    Toast.warning("分组名最多 40 个字符");
    return;
  }
  if (description.length > 200) {
    Toast.warning("分组说明最多 200 个字符");
    return;
  }
  let order: number | null = null;
  const orderText = String(groupForm.order ?? "").trim();
  if (orderText !== "") {
    if (!/^\d+$/.test(orderText)) {
      Toast.warning("排序需为整数");
      return;
    }
    order = Number(orderText);
    if (order > 9999) {
      Toast.warning("排序需在 0–9999 之间");
      return;
    }
  }
  if (
    groups.value.some(
      (group) =>
        group.spec.displayName === displayName &&
        group.metadata.name !== editingGroup.value?.metadata.name
    )
  ) {
    Toast.warning("分组名已存在");
    return;
  }

  savingGroup.value = true;
  try {
    if (editingGroup.value) {
      const next: ShowGroup = JSON.parse(JSON.stringify(editingGroup.value));
      next.spec.displayName = displayName;
      next.spec.description = description || undefined;
      next.spec.order = order;
      await updateGroup(next);
      Toast.success("分组已更新");
    } else {
      const next = newGroup(displayName);
      next.spec.description = description || undefined;
      next.spec.order = order;
      await createGroup(next);
      Toast.success("分组已创建");
    }
    resetGroupForm();
    // A rename rewrites ShowType.spec.group on the server.
    await Promise.all([refreshGroups(), refresh()]);
  } catch (e) {
    Toast.error(errorMessage(e));
  } finally {
    savingGroup.value = false;
  }
}

function removeGroup(group: ShowGroup) {
  const assigned = groupTypeCount(group.spec.displayName);
  if (assigned > 0) {
    Toast.warning(
      `无法删除：还有 ${assigned} 个类型属于「${group.spec.displayName}」，请先调整这些类型的分组`
    );
    return;
  }
  Dialog.warning({
    title: "删除分组",
    description: `确认删除分组「${group.spec.displayName}」？该分组当前没有类型。`,
    confirmText: "删除",
    cancelText: "取消",
    confirmType: "danger",
    onConfirm: async () => {
      try {
        await deleteGroup(group.metadata.name);
        Toast.success("分组已删除");
        // Halo's list index can lag behind a successful delete.
        groups.value = groups.value.filter(
          (item) => item.metadata.name !== group.metadata.name
        );
        if (editingGroup.value?.metadata.name === group.metadata.name) {
          resetGroupForm();
        }
        await refreshGroups();
      } catch (e) {
        Toast.error(errorMessage(e));
      }
    },
  });
}
</script>

<template>
  <div class="sd-toolbar" style="padding: 0; border: 0">
    <div>
      <div class="sd-card__title">类型与字段</div>
      <div class="sd-help">类型是数据定义，字段决定动态表单与接口返回的形状。</div>
    </div>
    <div class="sd-toolbar__spacer"></div>
    <VButton size="sm" @click="openGroupManager">分组管理</VButton>
    <VButton type="primary" size="sm" @click="openCreateType">
      <template #icon><RiAddLine /></template>
      新建类型
    </VButton>
  </div>

  <div v-if="loading && types.length === 0" class="sd-card sd-empty">
    <VLoading />
  </div>
  <div v-else-if="error && types.length === 0" class="sd-card sd-empty">
    {{ error }}
    <div style="margin-top: 10px">
      <VButton size="sm" @click="bootstrap">重试</VButton>
    </div>
  </div>
  <VEmpty
    v-else-if="types.length === 0"
    title="还没有类型"
    message="先新建一个类型（例如「视频」），再为它定义字段。"
  >
    <template #actions>
      <VButton type="primary" @click="openCreateType">新建类型</VButton>
    </template>
  </VEmpty>

  <div v-else class="sd-split">
    <div class="sd-card sd-type-list">
      <div class="sd-card__head">
        <div class="sd-card__title">类型 <span class="sd-card__sub">{{ types.length }} 个</span></div>
        <VButton size="sm" @click="openCreateType">
          <template #icon><RiAddLine /></template>
        </VButton>
      </div>
      <div class="sd-type-list__body">
        <template
          v-for="group in groupedTypes"
          :key="group.name || '__ungrouped__'"
        >
          <div v-if="hasGroups" class="sd-type-group__title">
            <span class="sd-type-group__name">
              {{ group.name || "未分组" }}
            </span>
            <span class="sd-type-group__count">{{ group.types.length }}</span>
          </div>
          <div
            v-for="type in group.types"
            :key="type.metadata.name"
            class="sd-type-item"
            :class="{ active: type.spec.slug === selectedSlug }"
            @click="selectType(type)"
          >
            <div class="sd-type-item__icon"><RiDatabase2Line /></div>
            <div style="min-width: 0">
              <div class="sd-type-item__name">
                {{ type.spec.displayName }}
                <span class="sd-chip sd-chip--muted">{{ type.spec.slug }}</span>
                <span v-if="type.spec.enabled === false" class="sd-chip sd-chip--danger">
                  停用
                </span>
              </div>
              <div class="sd-type-item__meta">
                {{ type.spec.fields?.length ?? 0 }} 个字段 ·
                {{ recordCounts[type.spec.slug] ?? 0 }}
                {{ type.spec.maxRecords ? `/ ${type.spec.maxRecords}` : "" }} 条数据
              </div>
              <div
                v-if="(endpointCounts[type.spec.slug] ?? 0) + (referenceCounts[type.spec.slug] ?? 0) > 0"
                class="sd-type-item__meta"
              >
                被 {{ endpointCounts[type.spec.slug] ?? 0 }} 个接口 /
                {{ referenceCounts[type.spec.slug] ?? 0 }} 个字段引用
              </div>
            </div>
          </div>
        </template>
      </div>
      <div class="sd-table__foot">
        <span class="sd-hint">类型与字段都是数据，保存即生效</span>
        <VButton size="sm" @click="selectedType && openEditType(selectedType)">
          编辑类型
        </VButton>
      </div>
    </div>

    <FieldEditor
      v-if="selectedType"
      :key="selectedType.metadata.name + selectedType.metadata.version"
      :type="selectedType"
      :types="types"
      :record-count="recordCounts[selectedType.spec.slug] ?? 0"
      @saved="onSaved"
      @delete="onDeleteType"
    />
  </div>

  <VModal
    v-if="typeModalVisible"
    :title="editingType ? '编辑类型' : '新建类型'"
    :width="520"
    @close="typeModalVisible = false"
  >
    <div class="sd-form-grid">
      <div class="sd-form-item">
        <label>显示名 <span class="sd-required">*</span></label>
        <input
          v-model="typeForm.displayName"
          class="sd-input"
          maxlength="60"
          placeholder="例如：视频"
        />
      </div>
      <div class="sd-form-item">
        <label>slug <span class="sd-required">*</span></label>
        <input
          v-model="typeForm.slug"
          class="sd-input sd-mono"
          maxlength="32"
          :disabled="Boolean(editingType) && !slugEditable"
          placeholder="video"
        />
        <div class="sd-help">
          {{
            editingType
              ? slugEditable
                ? "当前没有记录、接口或字段引用，可修改 slug"
                : "已有记录、接口或字段引用，slug 不能修改"
              : "小写字母开头，只含小写字母、数字、短横线"
          }}
        </div>
      </div>
      <div class="sd-form-item span-2">
        <label>分组</label>
        <select v-model="typeForm.group" class="sd-select">
          <option value="">未分组</option>
          <option
            v-for="group in groups"
            :key="group.metadata.name"
            :value="group.spec.displayName"
          >
            {{ group.spec.displayName }}
          </option>
          <option v-if="typeGroupMissing" :value="typeForm.group">
            {{ typeForm.group }}（未管理分组）
          </option>
        </select>
        <div class="sd-help">
          分组的创建、排序和重命名在「分组管理」中维护；这里只负责把类型放进某个分组。
        </div>
      </div>
      <div class="sd-form-item span-2">
        <label>说明</label>
        <textarea
          v-model="typeForm.description"
          class="sd-textarea"
          maxlength="200"
          placeholder="后台列表提示，可留空"
        />
      </div>
      <div class="sd-form-item span-2">
        <label>最多条目数</label>
        <input
          v-model="typeForm.maxRecords"
          class="sd-input sd-mono"
          type="number"
          min="1"
          max="1000"
          step="1"
          placeholder="留空表示不限制"
        />
        <div class="sd-help">
          留空不限制；填 1 表示该类型只保留一条站点配置。调低上限不会删除已有条目。
        </div>
        <div
          v-if="
            editingType &&
            typeForm.maxRecords !== '' &&
            Number(typeForm.maxRecords) <
              (recordCounts[editingType.spec.slug] ?? 0)
          "
          class="sd-help"
          style="color: var(--warning-color, #d97706)"
        >
          该类型当前已有 {{ recordCounts[editingType.spec.slug] ?? 0 }} 条，
          超过新上限；已有条目会保留，但无法再新建。
        </div>
      </div>
      <div class="sd-system-row">
        <div class="sd-system-row__left">启用该类型</div>
        <VSwitch v-model="typeForm.enabled" />
      </div>
    </div>
    <template #footer>
      <div class="sd-row-gap" style="justify-content: flex-end; width: 100%">
        <VButton size="sm" @click="typeModalVisible = false">取消</VButton>
        <VButton size="sm" type="primary" :loading="savingType" @click="saveType">
          保存
        </VButton>
      </div>
    </template>
  </VModal>

  <VModal
    v-if="groupModalVisible"
    title="分组管理"
    :width="640"
    @close="groupModalVisible = false"
  >
    <div class="sd-group-form">
      <div class="sd-form-grid">
        <div class="sd-form-item">
          <label>{{ editingGroup ? "重命名分组" : "新建分组" }}</label>
          <input
            v-model="groupForm.displayName"
            class="sd-input"
            maxlength="40"
            placeholder="例如：导航"
          />
        </div>
        <div class="sd-form-item">
          <label>排序</label>
          <input
            v-model="groupForm.order"
            class="sd-input sd-mono"
            type="number"
            min="0"
            max="9999"
            step="1"
            placeholder="默认 100"
          />
        </div>
        <div class="sd-form-item span-2">
          <label>说明</label>
          <input
            v-model="groupForm.description"
            class="sd-input"
            maxlength="200"
            placeholder="可留空"
          />
        </div>
      </div>
      <div class="sd-row-gap">
        <VButton
          size="sm"
          type="primary"
          :loading="savingGroup"
          @click="saveGroupForm"
        >
          {{ editingGroup ? "保存修改" : "添加分组" }}
        </VButton>
        <VButton v-if="editingGroup" size="sm" @click="resetGroupForm">
          取消编辑
        </VButton>
      </div>
    </div>

    <div class="sd-group-list">
      <div v-if="groups.length === 0" class="sd-help">
        还没有分组，先在上方新建一个。
      </div>
      <div
        v-for="group in groups"
        :key="group.metadata.name"
        class="sd-group-row"
      >
        <div class="sd-group-row__main">
          <div class="sd-group-row__name">{{ group.spec.displayName }}</div>
          <div class="sd-group-row__meta">
            排序 {{ group.spec.order ?? 100 }} ·
            {{ groupTypeCount(group.spec.displayName) }} 个类型
            <template v-if="group.spec.description">
              · {{ group.spec.description }}
            </template>
          </div>
        </div>
        <div class="sd-row-gap">
          <VButton size="sm" @click="editGroup(group)">编辑</VButton>
          <VButton size="sm" type="danger" @click="removeGroup(group)">
            删除
          </VButton>
        </div>
      </div>
    </div>

    <template #footer>
      <div class="sd-row-gap" style="justify-content: flex-end; width: 100%">
        <VButton size="sm" @click="groupModalVisible = false">关闭</VButton>
      </div>
    </template>
  </VModal>
</template>