<script lang="ts" setup>
import { computed, onMounted, ref, watchEffect } from "vue";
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
  createRecord,
  deleteRecord,
  errorMessage,
  listRecords,
  updateRecord,
  type FieldDef,
  type ShowRecord,
  type ShowType,
} from "@/api";
import { useShowDataTypes } from "@/composables/useShowDataTypes";
import {
  compareGroupNames,
  useShowDataGroups,
} from "@/composables/useShowDataGroups";
import DynamicForm from "./DynamicForm.vue";
import RiAddLine from "~icons/ri/add-line";
import RiEditLine from "~icons/ri/edit-line";
import RiDeleteBinLine from "~icons/ri/delete-bin-line";
import RiArrowUpLine from "~icons/ri/arrow-up-line";
import RiArrowDownLine from "~icons/ri/arrow-down-line";

const { types, ensure, error: typesError } = useShowDataTypes();
const { groups, ensure: ensureGroups } = useShowDataGroups();

const selectedSlug = ref("");
/** Full sorted list for the selected type; the table renders one page of it. */
const allRecords = ref<ShowRecord[]>([]);
const records = ref<ShowRecord[]>([]);
const total = ref(0);
const page = ref(1);
const size = 20;
const loading = ref(false);
const error = ref("");
const coverErrors = ref<Record<string, boolean>>({});
const selectedNames = ref<string[]>([]);
const moving = ref(false);
/** Guards against a slow request for the previous type overwriting the new one. */
let loadSeq = 0;

const selectedType = computed(() =>
  types.value.find((type) => type.spec.slug === selectedSlug.value)
);

interface TypeGroup {
  name: string;
  types: ShowType[];
}

/** Mirrors TypesPanel: managed group order first, ungrouped last. */
const groupedTypes = computed<TypeGroup[]>(() => {
  const buckets = new Map<string, ShowType[]>();
  for (const type of types.value) {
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
});

const hasGroups = computed(() =>
  groupedTypes.value.some((group) => group.name !== "")
);

const fields = computed<FieldDef[]>(() => selectedType.value?.spec.fields ?? []);

/** null/undefined means the type accepts any number of records. */
const maxRecords = computed<number | null>(
  () => selectedType.value?.spec.maxRecords ?? null
);

const limitReached = computed(
  () => maxRecords.value != null && total.value >= maxRecords.value
);

const SCALAR_TYPES = ["text", "number", "date", "select", "url", "boolean", "color"];

const titleField = computed<FieldDef | undefined>(() => {
  const list = fields.value;
  return (
    list.find((field) => field.key === "title" && SCALAR_TYPES.includes(field.type)) ??
    list.find((field) => field.key === "title") ??
    list.find((field) => SCALAR_TYPES.includes(field.type)) ??
    list.find((field) => field.type === "textarea") ??
    list[0]
  );
});

const subtitleField = computed<FieldDef | undefined>(() =>
  fields.value.find(
    (field) =>
      field.type === "textarea" && field.key !== titleField.value?.key
  )
);

const coverField = computed<FieldDef | undefined>(() =>
  fields.value.find((field) => field.type === "image")
);

/**
 * Every field except the ones already rendered in the title/cover cells gets
 * its own column. Media, list and reference fields are rendered by type below;
 * filtering them out used to hide them from the list entirely.
 */
const displayFields = computed(() =>
  fields.value.filter(
    (field) =>
      field.key !== titleField.value?.key &&
      field.key !== coverField.value?.key &&
      field.key !== subtitleField.value?.key
  )
);

const totalPages = computed(() => Math.max(1, Math.ceil(total.value / size)));

function fieldValue(record: ShowRecord, field?: FieldDef): string {
  if (!field) {
    return "";
  }
  return record.spec.data?.[field.key] ?? "";
}

function isListField(field: FieldDef): boolean {
  return field.type === "list" || field.type === "list_image";
}

function listItemType(field: FieldDef): string {
  if (field.type === "list_image") {
    return "image";
  }
  return field.itemType || "text";
}

function formatListItem(item: string, itemType: string): string {
  return itemType === "boolean" ? (item === "true" ? "是" : "否") : item;
}

function formatValue(field: FieldDef, value: string): string {
  if (!value) {
    return "—";
  }
  if (isListField(field)) {
    const separator = field.listSeparator || "|";
    const itemType = listItemType(field);
    const items = value
      .split(separator)
      .map((item) => item.trim())
      .filter(Boolean)
      .map((item) => formatListItem(item, itemType));
    return items.length > 3
      ? `${items.slice(0, 3).join(" / ")} +${items.length - 3}`
      : items.join(" / ");
  }
  if (field.type === "boolean") {
    return value === "true" ? "是" : "否";
  }
  return value;
}

/* ------------------------- reference labels -------------------------- */

/** Referenced records keyed by type slug then record name, so cells can show
    the display value instead of the raw metadata name. */
const refRecords = ref<Record<string, Record<string, ShowRecord>>>({});
let refSeq = 0;

async function loadReferenceRecords(currentFields: FieldDef[]) {
  const slugs = Array.from(
    new Set(
      currentFields
        .filter((field) => field.type === "reference" && field.refTypeSlug)
        .map((field) => field.refTypeSlug as string)
    )
  );
  const seq = ++refSeq;
  if (slugs.length === 0) {
    refRecords.value = {};
    return;
  }
  const next: Record<string, Record<string, ShowRecord>> = {};
  await Promise.all(
    slugs.map(async (slug) => {
      try {
        const items = await listRecords(slug);
        next[slug] = Object.fromEntries(
          items.map((item) => [item.metadata.name, item])
        );
      } catch {
        // Unresolved references fall back to the raw name in referenceLabel.
        next[slug] = {};
      }
    })
  );
  if (seq === refSeq) {
    refRecords.value = next;
  }
}

function referenceLabel(field: FieldDef, name: string): string {
  const target = field.refTypeSlug
    ? refRecords.value[field.refTypeSlug]?.[name]
    : undefined;
  const label = target?.spec.data?.[field.refDisplayField || "title"];
  return label || name;
}

function referenceText(field: FieldDef, value: string): string {
  if (field.multiple) {
    const separator = field.listSeparator || "|";
    return value
      .split(separator)
      .map((item) => item.trim())
      .filter(Boolean)
      .map((name) => referenceLabel(field, name))
      .join(" / ");
  }
  return referenceLabel(field, value.trim());
}

function cellText(record: ShowRecord, field: FieldDef): string {
  const value = fieldValue(record, field);
  if (!value) {
    return "";
  }
  if (field.type === "reference") {
    return referenceText(field, value);
  }
  return formatValue(field, value);
}

/** Last path segment, percent-decoded: upload URLs are unreadable raw. */
function fileName(url: string): string {
  if (!url) {
    return "";
  }
  let name = url;
  try {
    const path = new URL(url, window.location.origin).pathname;
    name = path.split("/").filter(Boolean).pop() || url;
  } catch {
    name = url.split("?")[0]?.split("/").pop() || url;
  }
  try {
    return decodeURIComponent(name);
  } catch {
    return name;
  }
}

async function loadRecords() {
  const seq = ++loadSeq;
  const slug = selectedSlug.value;
  if (!slug) {
    allRecords.value = [];
    records.value = [];
    total.value = 0;
    loading.value = false;
    void loadReferenceRecords([]);
    return;
  }
  loading.value = true;
  void loadReferenceRecords(fields.value);
  error.value = "";
  try {
    // Load all records so weight ordering is global, not just inside the
    // server's default page. The design's data volume is small (<=500).
    const all = await listRecords(slug);
    if (seq !== loadSeq) {
      return;
    }
    const sorted = [...all].sort(
      (left, right) =>
        (left.spec.weight ?? 100) - (right.spec.weight ?? 100) ||
        left.metadata.name.localeCompare(right.metadata.name)
    );
    allRecords.value = sorted;
    total.value = sorted.length;
    selectedNames.value = [];
    if (page.value > 1 && (page.value - 1) * size >= sorted.length) {
      page.value = 1;
    }
    const start = (page.value - 1) * size;
    records.value = sorted.slice(start, start + size);
    coverErrors.value = {};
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

async function bootstrap() {
  await Promise.all([ensure(), ensureGroups()]);
  if (!selectedSlug.value && types.value.length > 0) {
    selectedSlug.value = types.value[0]?.spec.slug ?? "";
  }
  if (!types.value.some((type) => type.spec.slug === selectedSlug.value)) {
    selectedSlug.value = types.value[0]?.spec.slug ?? "";
  }
  page.value = 1;
  await loadRecords();
}

onMounted(bootstrap);

async function onTypeChange(event: Event) {
  selectedSlug.value = (event.target as HTMLSelectElement).value;
  page.value = 1;
  await loadRecords();
}

function coverErrorKey(record: ShowRecord, fieldKey: string): string {
  return `${record.metadata.name}:${fieldKey}`;
}

function markCoverError(record: ShowRecord, fieldKey: string) {
  coverErrors.value = {
    ...coverErrors.value,
    [coverErrorKey(record, fieldKey)]: true,
  };
}

/** allRecords already holds the whole (sorted) type, so paging is client-side. */
function renderPage() {
  const start = (page.value - 1) * size;
  records.value = allRecords.value.slice(start, start + size);
  selectedNames.value = [];
  coverErrors.value = {};
}

function previousPage() {
  if (page.value > 1) {
    page.value -= 1;
    renderPage();
  }
}

function nextPage() {
  if (page.value < totalPages.value) {
    page.value += 1;
    renderPage();
  }
}

/* ---------------------------- edit modal ----------------------------- */

const modalVisible = ref(false);
const editingRecord = ref<ShowRecord | null>(null);
const formType = ref<ShowType | null>(null);
const saving = ref(false);
const formRef = ref<{ submit: () => void } | null>(null);

function openCreate() {
  if (!selectedType.value) {
    Toast.warning("请先创建类型");
    return;
  }
  if (limitReached.value) {
    Toast.warning(
      maxRecords.value === 1
        ? "该类型仅允许 1 条数据，请直接编辑现有条目"
        : `该类型最多允许 ${maxRecords.value} 条数据`
    );
    return;
  }
  editingRecord.value = null;
  formType.value = selectedType.value;
  modalVisible.value = true;
}

function openEdit(record: ShowRecord) {
  editingRecord.value = record;
  formType.value = selectedType.value ?? null;
  modalVisible.value = true;
}

function saveForm() {
  formRef.value?.submit();
}

async function onSave(record: ShowRecord) {
  if (saving.value) {
    return;
  }
  saving.value = true;
  try {
    if (editingRecord.value) {
      await updateRecord(record);
      Toast.success("条目已更新");
    } else {
      await createRecord(record);
      Toast.success("条目已创建");
    }
    modalVisible.value = false;
    await loadRecords();
  } catch (e) {
    Toast.error(errorMessage(e));
  } finally {
    saving.value = false;
  }
}

function removeRecord(record: ShowRecord) {
  const title = fieldValue(record, titleField.value) || record.metadata.name;
  Dialog.warning({
    title: "删除条目",
    description: `确认删除「${title}」？删除后无法恢复。`,
    confirmText: "删除",
    cancelText: "取消",
    confirmType: "danger",
    onConfirm: async () => {
      try {
        await deleteRecord(record.metadata.name);
        Toast.success("条目已删除");
        // Remove the row locally instead of trusting the list index, which can
        // lag behind the delete for a moment.
        const alive = (item: ShowRecord) =>
          item.metadata.name !== record.metadata.name;
        records.value = records.value.filter(alive);
        allRecords.value = allRecords.value.filter(alive);
        total.value = Math.max(0, total.value - 1);
        if (records.value.length === 0 && page.value > 1) {
          page.value -= 1;
          await loadRecords();
        }
      } catch (e) {
        Toast.error(errorMessage(e));
      }
    },
  });
}

async function toggleEnabled(record: ShowRecord, value: boolean) {
  try {
    const next: ShowRecord = JSON.parse(JSON.stringify(record));
    next.spec.enabled = value;
    const saved = await updateRecord(next);
    Toast.success(value ? "已启用" : "已停用");
    const index = records.value.findIndex(
      (item) => item.metadata.name === record.metadata.name
    );
    if (index >= 0) {
      records.value[index] = saved;
    }
  } catch (e) {
    Toast.error(errorMessage(e));
  }
}

async function changeWeight(record: ShowRecord, event: Event) {
  const input = event.target as HTMLInputElement;
  const raw = input.value.trim();
  const current = record.spec.weight ?? 100;
  if (raw === "") {
    // Clearing the field must not silently write weight=0.
    input.value = String(current);
    return;
  }
  // The extension schema stores an integer.
  const value = Math.trunc(Number(raw));
  if (!Number.isFinite(value)) {
    input.value = String(current);
    return;
  }
  input.value = String(value);
  if (value === record.spec.weight) {
    return;
  }
  try {
    const next: ShowRecord = JSON.parse(JSON.stringify(record));
    next.spec.weight = value;
    await updateRecord(next);
    Toast.success("权重已更新");
    await loadRecords();
  } catch (e) {
    input.value = String(current);
    Toast.error(errorMessage(e));
  }
}

/* --------------------------- reordering ------------------------------ */

function withWeight(record: ShowRecord, weight: number): ShowRecord {
  const next: ShowRecord = JSON.parse(JSON.stringify(record));
  next.spec.weight = weight;
  return next;
}

function globalIndex(record: ShowRecord): number {
  return allRecords.value.findIndex(
    (item) => item.metadata.name === record.metadata.name
  );
}

function canMove(record: ShowRecord, delta: -1 | 1): boolean {
  const index = globalIndex(record);
  return index >= 0 && index + delta >= 0 && index + delta < allRecords.value.length;
}

async function moveRecord(record: ShowRecord, delta: -1 | 1) {
  if (moving.value) {
    return;
  }
  const index = globalIndex(record);
  const target = index + delta;
  const other = allRecords.value[target];
  if (index < 0 || !other) {
    return;
  }
  moving.value = true;
  try {
    const currentWeight = record.spec.weight ?? 100;
    const otherWeight = other.spec.weight ?? 100;
    if (currentWeight !== otherWeight) {
      // Swap the sort values of the two adjacent records.
      await updateRecord(withWeight(record, otherWeight));
      await updateRecord(withWeight(other, currentWeight));
    } else {
      // Equal weights fall back to name ordering, so swapping values changes
      // nothing. Renumber the whole type in the target order instead, which
      // also keeps later moves as plain swaps.
      const reordered = [...allRecords.value];
      [reordered[index], reordered[target]] = [reordered[target]!, reordered[index]!];
      await Promise.all(
        reordered.map((item, position) => {
          const weight = (position + 1) * 10;
          if ((item.spec.weight ?? 100) === weight) {
            return Promise.resolve();
          }
          return updateRecord(withWeight(item, weight));
        })
      );
    }
    // Keep the moved record visible when it crosses a page boundary.
    page.value = Math.floor(target / size) + 1;
    await loadRecords();
    Toast.success(delta < 0 ? "已上移" : "已下移");
  } catch (e) {
    Toast.error(errorMessage(e));
    await loadRecords();
  } finally {
    moving.value = false;
  }
}

/* --------------------------- batch delete ---------------------------- */

const selectedSet = computed(() => new Set(selectedNames.value));

const pageAllSelected = computed(
  () =>
    records.value.length > 0 &&
    records.value.every((record) => selectedSet.value.has(record.metadata.name))
);

const pageSomeSelected = computed(
  () =>
    records.value.some((record) => selectedSet.value.has(record.metadata.name)) &&
    !pageAllSelected.value
);

const headerCheckbox = ref<HTMLInputElement | null>(null);

watchEffect(() => {
  if (headerCheckbox.value) {
    headerCheckbox.value.indeterminate = pageSomeSelected.value;
  }
});

function toggleSelect(record: ShowRecord, checked: boolean) {
  const name = record.metadata.name;
  if (checked) {
    if (!selectedSet.value.has(name)) {
      selectedNames.value = [...selectedNames.value, name];
    }
  } else {
    selectedNames.value = selectedNames.value.filter((item) => item !== name);
  }
}

function toggleSelectAll(checked: boolean) {
  const pageNames = records.value.map((record) => record.metadata.name);
  if (checked) {
    selectedNames.value = Array.from(new Set([...selectedNames.value, ...pageNames]));
  } else {
    selectedNames.value = selectedNames.value.filter(
      (name) => !pageNames.includes(name)
    );
  }
}

function batchRemove() {
  const names = [...selectedNames.value];
  if (names.length === 0) {
    return;
  }
  Dialog.warning({
    title: "批量删除条目",
    description: `确认删除选中的 ${names.length} 个条目？删除后无法恢复。`,
    confirmText: "删除",
    cancelText: "取消",
    confirmType: "danger",
    onConfirm: async () => {
      try {
        const results = await Promise.allSettled(
          names.map((name) => deleteRecord(name))
        );
        const failed = results.filter(
          (result) => result.status === "rejected"
        ) as PromiseRejectedResult[];
        const succeeded = results.length - failed.length;
        if (succeeded > 0) {
          Toast.success(`已删除 ${succeeded} 条`);
        }
        if (failed.length > 0) {
          Toast.error(
            `${failed.length} 条删除失败：${errorMessage(failed[0]?.reason)}`
          );
        }
        selectedNames.value = [];
        await loadRecords();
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
      <div class="sd-card__title">数据条目</div>
      <div class="sd-help">按类型维护展示内容；表单由字段定义实时生成。</div>
    </div>
    <div class="sd-toolbar__spacer"></div>
    <VButton
      size="sm"
      type="primary"
      :disabled="types.length === 0 || limitReached"
      :title="limitReached ? '已达该类型的条目上限' : undefined"
      @click="openCreate"
    >
      <template #icon><RiAddLine /></template>
      新建条目
    </VButton>
  </div>

  <template v-if="typesError && types.length === 0">
    <div class="sd-card sd-empty">
      {{ typesError }}
      <div style="margin-top: 10px">
        <VButton size="sm" @click="bootstrap">重试</VButton>
      </div>
    </div>
  </template>

  <template v-else-if="types.length === 0">
    <VEmpty title="还没有类型" message="先到「类型与字段」新建类型，再回来添加条目。" />
  </template>

  <template v-else>
    <div class="sd-toolbar" style="padding: 0; border: 0">
      <select
        class="sd-select"
        style="width: 220px"
        :value="selectedSlug"
        @change="onTypeChange"
      >
        <template v-if="hasGroups">
          <optgroup
            v-for="group in groupedTypes"
            :key="group.name || '__ungrouped__'"
            :label="group.name || '未分组'"
          >
            <option
              v-for="type in group.types"
              :key="type.spec.slug"
              :value="type.spec.slug"
            >
              {{ type.spec.displayName }}（{{ type.spec.slug }}）
              {{ type.spec.enabled === false ? " · 已停用" : "" }}
            </option>
          </optgroup>
        </template>
        <template v-else>
          <option v-for="type in types" :key="type.spec.slug" :value="type.spec.slug">
            {{ type.spec.displayName }}（{{ type.spec.slug }}）
            {{ type.spec.enabled === false ? " · 已停用" : "" }}
          </option>
        </template>
      </select>
      <span class="sd-chip sd-chip--muted">
        {{ total }}{{ maxRecords ? ` / ${maxRecords}` : "" }} 条
      </span>
      <span v-if="limitReached" class="sd-chip sd-chip--danger">已达上限</span>
      <VButton
        v-if="selectedNames.length > 0"
        size="sm"
        type="danger"
        @click="batchRemove"
      >
        <template #icon><RiDeleteBinLine /></template>
        批量删除（{{ selectedNames.length }}）
      </VButton>
      <div class="sd-toolbar__spacer"></div>
      <span class="sd-hint">权重小的在前 · 公开接口只返回启用项</span>
    </div>

    <div class="sd-card">
      <div v-if="loading" class="sd-empty"><VLoading /></div>
      <div v-else-if="error" class="sd-empty">
        {{ error }}
        <div style="margin-top: 10px">
          <VButton size="sm" @click="loadRecords">重试</VButton>
        </div>
      </div>
      <VEmpty
        v-else-if="records.length === 0"
        title="这个类型还没有数据"
        message="点击「新建条目」，表单会按当前字段定义生成。"
      >
        <template #actions>
          <VButton size="sm" type="primary" @click="openCreate">新建条目</VButton>
        </template>
      </VEmpty>

      <template v-else>
        <div class="sd-table-wrap">
          <table class="sd-table">
            <thead>
              <tr>
                <th class="sd-col-check">
                  <input
                    ref="headerCheckbox"
                    class="sd-check"
                    type="checkbox"
                    :checked="pageAllSelected"
                    :aria-label="pageAllSelected ? '取消全选' : '全选本页'"
                    @change="toggleSelectAll(($event.target as HTMLInputElement).checked)"
                  />
                </th>
                <th class="sd-col-title">
                  {{ titleField?.label || "标题" }}
                </th>
                <th v-if="coverField" class="sd-col-cover">
                  {{ coverField.label }}
                </th>
                <th
                  v-for="field in displayFields"
                  :key="field.key"
                  class="sd-col-field"
                >
                  {{ field.label }}
                </th>
                <th class="sd-col-weight">权重</th>
                <th class="sd-col-status">状态</th>
                <th class="sd-col-actions">操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="record in records" :key="record.metadata.name">
                <td class="sd-col-check">
                  <input
                    class="sd-check"
                    type="checkbox"
                    :checked="selectedSet.has(record.metadata.name)"
                    :aria-label="`选择 ${fieldValue(record, titleField) || record.metadata.name}`"
                    @change="toggleSelect(record, ($event.target as HTMLInputElement).checked)"
                  />
                </td>
                <td class="sd-col-title">
                  <span class="sd-title">
                    {{ fieldValue(record, titleField) || record.metadata.name }}
                  </span>
                  <span v-if="subtitleField" class="sd-subtitle">
                    {{ fieldValue(record, subtitleField) || "—" }}
                  </span>
                </td>
                <td v-if="coverField" class="sd-col-cover">
                  <img
                    v-if="fieldValue(record, coverField) && !coverErrors[coverErrorKey(record, coverField.key)]"
                    class="sd-thumb"
                    :src="fieldValue(record, coverField)"
                    alt=""
                    @error="markCoverError(record, coverField.key)"
                  />
                  <span
                    v-else-if="coverErrors[coverErrorKey(record, coverField.key)]"
                    class="sd-thumb--broken"
                  >
                    失效
                  </span>
                  <span v-else class="sd-table__empty">—</span>
                </td>
                <td v-for="field in displayFields" :key="field.key" class="sd-col-field">
                  <template v-if="field.type === 'image'">
                    <img
                      v-if="fieldValue(record, field) && !coverErrors[coverErrorKey(record, field.key)]"
                      class="sd-thumb sd-thumb--sm"
                      :src="fieldValue(record, field)"
                      alt=""
                      @error="markCoverError(record, field.key)"
                    />
                    <span
                      v-else-if="coverErrors[coverErrorKey(record, field.key)]"
                      class="sd-table__empty"
                    >
                      失效
                    </span>
                    <span v-else class="sd-table__empty">—</span>
                  </template>
                  <a
                    v-else-if="field.type === 'video' && fieldValue(record, field)"
                    class="sd-cell-link sd-cell-ellipsis"
                    :href="fieldValue(record, field)"
                    :title="fieldValue(record, field)"
                    target="_blank"
                    rel="noopener noreferrer"
                  >
                    {{ fileName(fieldValue(record, field)) }}
                  </a>
                  <span
                    v-else
                    class="sd-cell-ellipsis"
                    :class="{ 'sd-table__empty': !fieldValue(record, field) }"
                    :title="cellText(record, field)"
                  >
                    {{ cellText(record, field) || "—" }}
                  </span>
                </td>
                <td class="sd-col-weight">
                  <input
                    class="sd-input sd-mono"
                    style="width: 62px; height: 28px"
                    type="number"
                    step="1"
                    :value="record.spec.weight ?? 100"
                    @change="changeWeight(record, $event)"
                  />
                </td>
                <td class="sd-col-status">
                  <div class="sd-switch-row">
                    <VSwitch
                      :model-value="record.spec.enabled !== false"
                      @update:model-value="toggleEnabled(record, $event)"
                    />
                    <span>{{ record.spec.enabled === false ? "停用" : "启用" }}</span>
                  </div>
                </td>
                <td class="sd-col-actions">
                  <div class="sd-table__actions">
                    <VButton
                      size="sm"
                      title="上移"
                      :disabled="moving || !canMove(record, -1)"
                      @click="moveRecord(record, -1)"
                    >
                      <template #icon><RiArrowUpLine /></template>
                    </VButton>
                    <VButton
                      size="sm"
                      title="下移"
                      :disabled="moving || !canMove(record, 1)"
                      @click="moveRecord(record, 1)"
                    >
                      <template #icon><RiArrowDownLine /></template>
                    </VButton>
                    <VButton size="sm" title="编辑条目" @click="openEdit(record)">
                      <template #icon><RiEditLine /></template>
                      <span class="sd-edit-label">编辑</span>
                    </VButton>
                    <VButton
                      size="sm"
                      title="删除条目"
                      class="sd-danger-btn"
                      @click="removeRecord(record)"
                    >
                      <template #icon><RiDeleteBinLine /></template>
                    </VButton>
                  </div>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <div class="sd-table__foot">
          <span>共 {{ total }} 条 · 每页 {{ size }} 条</span>
          <div class="sd-row-gap">
            <VButton size="sm" :disabled="page <= 1" @click="previousPage">上一页</VButton>
            <span class="sd-mono">{{ page }} / {{ totalPages }}</span>
            <VButton size="sm" :disabled="page >= totalPages" @click="nextPage">下一页</VButton>
          </div>
        </div>
      </template>
    </div>
  </template>

  <VModal
    v-if="modalVisible && formType"
    :title="editingRecord ? '编辑条目' : '新建条目'"
    :width="720"
    @close="modalVisible = false"
  >
    <div class="sd-row-gap" style="margin-bottom: 12px">
      <span class="sd-chip sd-chip--mint">{{ formType.spec.displayName }}</span>
      <span class="sd-hint">字段由类型定义实时生成；空值允许保存。</span>
    </div>
    <DynamicForm
      ref="formRef"
      :key="editingRecord?.metadata.name ?? 'new'"
      :type="formType"
      :record="editingRecord"
      @save="onSave"
    />
    <template #footer>
      <div class="sd-row-gap" style="justify-content: flex-end; width: 100%">
        <span class="sd-hint" style="margin-right: auto">
          保存走 console 端点，会做 key / 类型 / 引用校验
        </span>
        <VButton size="sm" @click="modalVisible = false">取消</VButton>
        <VButton size="sm" type="primary" :loading="saving" @click="saveForm">保存</VButton>
      </div>
    </template>
  </VModal>
</template>