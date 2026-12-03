<script lang="ts" setup>
import { ref, watch } from "vue";
import { Dialog, Toast, VButton, VEmpty, VSwitch } from "@halo-dev/components";
import {
  errorMessage,
  updateType,
  type FieldDef,
  type ShowType,
} from "@/api";
import RiAddLine from "~icons/ri/add-line";
import RiArrowUpLine from "~icons/ri/arrow-up-line";
import RiArrowDownLine from "~icons/ri/arrow-down-line";
import RiDeleteBinLine from "~icons/ri/delete-bin-line";
import ListInput from "./ListInput.vue";

const props = defineProps<{
  type: ShowType;
  types: ShowType[];
  recordCount: number;
}>();

const emit = defineEmits<{ saved: []; delete: [] }>();

const RESERVED_KEYS = new Set([
  "name",
  "total",
  "weight",
  "fields",
  "extras",
  "groups",
  "mode",
  "path",
  "type",
]);

/** `list_image` is a legacy alias and is normalized to `list + itemType=image` on load. */
const FIELD_TYPES = [
  "text",
  "textarea",
  "number",
  "date",
  "url",
  "image",
  "video",
  "select",
  "boolean",
  "color",
  "list",
  "reference",
];

const FIELD_TYPE_LABELS: Record<string, string> = {
  text: "单行文本",
  textarea: "多行文本",
  number: "数字",
  date: "日期",
  url: "链接",
  image: "图片",
  video: "视频",
  select: "下拉选项",
  boolean: "开关",
  color: "颜色",
  list: "列表",
  list_image: "图片列表（旧）",
  reference: "引用记录",
};

const LIST_ITEM_TYPES = [
  "text",
  "number",
  "date",
  "url",
  "image",
  "video",
  "color",
  "boolean",
  "select",
];

const LIST_ITEM_TYPE_LABELS: Record<string, string> = {
  text: "文本",
  number: "数字",
  date: "日期",
  url: "链接",
  image: "图片",
  video: "视频",
  color: "颜色",
  boolean: "开关",
  select: "下拉选项",
};

/** `_uid` is only a local row identity; it is stripped before saving. */
type EditableField = FieldDef & { _uid?: number };

const fields = ref<EditableField[]>([]);
const expandedIndex = ref<number | null>(null);
const saving = ref(false);
/** Row ids added since the last load. Their keys can still be renamed even when
 * the type already has records, because no record references them yet. */
const newUids = new Set<number>();
let rowSeq = 0;

function withUid(field: EditableField): EditableField {
  rowSeq += 1;
  field._uid = rowSeq;
  return field;
}

function normalizeField(field: EditableField): EditableField {
  if (field.type === "list_image") {
    field.type = "list";
    field.itemType = "image";
  } else if (field.type === "list") {
    field.itemType = field.itemType || "text";
  } else {
    delete field.itemType;
  }
  return field;
}

function cloneFields(source: FieldDef[] | undefined): EditableField[] {
  const cloned = JSON.parse(JSON.stringify(source ?? [])) as EditableField[];
  return cloned.map((field) => withUid(normalizeField(field)));
}

watch(
  () => props.type,
  () => {
    newUids.clear();
    fields.value = cloneFields(props.type.spec.fields);
    expandedIndex.value = null;
  },
  { immediate: true }
);

function keyLocked(field: EditableField): boolean {
  return props.recordCount > 0 && !newUids.has(field._uid ?? -1);
}

/** The separator is the on-disk list format; changing it re-decodes old values. */
function separatorLocked(field: EditableField): boolean {
  return isListField(field) && keyLocked(field);
}

function typeLabel(type: string): string {
  return FIELD_TYPE_LABELS[type] ?? type;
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

function usesSelect(field: FieldDef): boolean {
  return field.type === "select" ||
    (field.type === "list" && listItemType(field) === "select");
}

function fieldTypeLabel(field: FieldDef): string {
  if (field.type === "list") {
    const itemLabel = LIST_ITEM_TYPE_LABELS[listItemType(field)] ?? listItemType(field);
    return `列表 · ${itemLabel}`;
  }
  return typeLabel(field.type);
}

function nextKey(): string {
  let index = fields.value.length + 1;
  let key = `field${index}`;
  while (fields.value.some((field) => field.key === key)) {
    index += 1;
    key = `field${index}`;
  }
  return key;
}

function addField() {
  const field = withUid({
    key: nextKey(),
    label: "新字段",
    type: "text",
    order: fields.value.length,
  });
  newUids.add(field._uid as number);
  fields.value.push(field);
  expandedIndex.value = fields.value.length - 1;
}

function toggleConfig(index: number) {
  expandedIndex.value = expandedIndex.value === index ? null : index;
}

function move(index: number, delta: number) {
  const target = index + delta;
  if (target < 0 || target >= fields.value.length) {
    return;
  }
  const [item] = fields.value.splice(index, 1);
  if (item) {
    fields.value.splice(target, 0, item);
  }
  if (expandedIndex.value === index) {
    expandedIndex.value = target;
  } else if (expandedIndex.value === target) {
    expandedIndex.value = index;
  }
}

function removeField(index: number) {
  const field = fields.value[index];
  if (!field) {
    return;
  }
  Dialog.warning({
    title: "删除字段",
    description: `将从「${props.type.spec.displayName}」移除字段「${field.label}」。底层数据会保留，重建同 key 的字段即可恢复。`,
    confirmText: "删除",
    cancelText: "取消",
    confirmType: "danger",
    onConfirm: () => {
      fields.value.splice(index, 1);
      if (expandedIndex.value === index) {
        expandedIndex.value = null;
      } else if (expandedIndex.value !== null && expandedIndex.value > index) {
        expandedIndex.value -= 1;
      }
    },
  });
}

function defaultDisplayField(typeSlug: string): string {
  const fieldsOfTarget =
    props.types.find((type) => type.spec.slug === typeSlug)?.spec.fields ?? [];
  return (
    fieldsOfTarget.find((field) => field.key === "title")?.key ??
    fieldsOfTarget.find((field) => field.type === "text")?.key ??
    ""
  );
}

function targetFields(typeSlug: string | undefined): FieldDef[] {
  return props.types.find((type) => type.spec.slug === typeSlug)?.spec.fields ?? [];
}

function onRefTypeChange(field: EditableField) {
  const available = targetFields(field.refTypeSlug).map((item) => item.key);
  if (!field.refDisplayField || !available.includes(field.refDisplayField)) {
    field.refDisplayField = defaultDisplayField(field.refTypeSlug ?? "");
  }
}

function onTypeChange(field: EditableField) {
  if (field.type === "reference" && !field.refTypeSlug) {
    const target = props.types.find((type) => type.spec.slug !== props.type.spec.slug);
    field.refTypeSlug = target?.spec.slug ?? "";
    field.refDisplayField =
      field.refDisplayField || defaultDisplayField(field.refTypeSlug ?? "");
  }
  if (field.type === "list" && !field.itemType) {
    field.itemType = "text";
  }
  if (usesSelect(field) && !field.options) {
    field.options = [];
  }
  // Keep itemType while switching types so toggling back to "list" preserves
  // the chosen element type; save() still strips it for non-list fields.
}

function onItemTypeChange(field: EditableField) {
  if (listItemType(field) === "select" && !field.options) {
    field.options = [];
  }
}

function parseOptions(raw: string): string[] {
  return raw
    .split(/[,\n]/)
    .map((item) => item.trim())
    .filter((item) => item.length > 0);
}

function optionsText(field: FieldDef): string {
  return (field.options ?? []).join(", ");
}

function setOptions(field: FieldDef, raw: string) {
  field.options = parseOptions(raw);
}

function onOptionsInput(field: FieldDef, event: Event) {
  setOptions(field, (event.target as HTMLInputElement).value);
}

function onMultipleToggle(field: FieldDef, value: boolean) {
  field.multiple = value;
}

function validate(): string | null {
  if (fields.value.length > 200) {
    return "一个类型最多 200 个字段";
  }
  const keys = new Set<string>();
  for (const field of fields.value) {
    field.key = field.key.trim();
    field.label = field.label.trim();
    if (!/^[a-z][a-zA-Z0-9_]*$/.test(field.key)) {
      return `字段 key「${field.key}」不合法：需以小写字母开头，只含字母、数字、下划线`;
    }
    if (field.key.length > 40) {
      return `字段 key「${field.key}」最多 40 个字符`;
    }
    if (RESERVED_KEYS.has(field.key)) {
      return `字段 key「${field.key}」是保留字，请换一个`;
    }
    if (keys.has(field.key)) {
      return `字段 key「${field.key}」重复`;
    }
    keys.add(field.key);
    if (!field.label) {
      return `字段「${field.key}」缺少显示名`;
    }
    if (field.label.length > 60) {
      return `字段「${field.key}」的显示名最多 60 个字符`;
    }
    if (field.type === "reference" && !field.refTypeSlug) {
      return `引用字段「${field.label}」缺少目标类型`;
    }
    if (field.type === "list" && !LIST_ITEM_TYPES.includes(field.itemType ?? "text")) {
      return `列表字段「${field.label}」的元素类型不受支持`;
    }
    // An empty input means "use the default 20", not zero.
    const maxItems = Number(field.maxItems);
    if (
      isListField(field) &&
      field.maxItems !== undefined &&
      field.maxItems !== null &&
      String(field.maxItems).trim() !== "" &&
      (!Number.isFinite(maxItems) || maxItems <= 0)
    ) {
      return `列表字段「${field.label}」的最大条数必须大于 0`;
    }
  }
  return null;
}

async function save() {
  if (saving.value) {
    return;
  }
  const message = validate();
  if (message) {
    Toast.warning(message);
    return;
  }
  saving.value = true;
  try {
    const next: ShowType = JSON.parse(JSON.stringify(props.type)) as ShowType;
    next.spec.fields = fields.value.map((field, index) => {
      const item: EditableField = { ...field, order: index };
      delete item._uid;
      const usesList =
        item.type === "list" ||
        item.type === "list_image" ||
        (item.type === "reference" && Boolean(item.multiple));
      if (usesList) {
        const maxItems = Number(item.maxItems);
        item.maxItems =
          Number.isFinite(maxItems) && maxItems > 0
            ? Math.trunc(maxItems)
            : undefined;
        item.listSeparator = item.listSeparator?.trim() || undefined;
      } else {
        item.maxItems = undefined;
        item.listSeparator = undefined;
      }
      item.itemType =
        item.type === "list" && LIST_ITEM_TYPES.includes(item.itemType ?? "")
          ? item.itemType
          : undefined;
      item.refTypeSlug = item.refTypeSlug?.trim() || undefined;
      item.refDisplayField = item.refDisplayField?.trim() || undefined;
      return item;
    });
    await updateType(next);
    Toast.success("字段已保存");
    emit("saved");
  } catch (e) {
    Toast.error(errorMessage(e));
  } finally {
    saving.value = false;
  }
}

function chipClass(type: string): string {
  switch (type) {
    case "image":
      return "sd-chip--navy";
    case "video":
      return "sd-chip--navy";
    case "list":
    case "list_image":
      return "sd-chip--amber";
    case "select":
    case "reference":
      return "sd-chip--mint";
    default:
      return "sd-chip--muted";
  }
}
</script>

<template>
  <div class="sd-card sd-editor">
    <div class="sd-card__head">
      <div>
        <div class="sd-card__title">
          {{ type.spec.displayName }}
          <span class="sd-chip sd-chip--mint">{{ type.spec.slug }}</span>
          <span class="sd-chip" :class="type.spec.enabled === false ? 'sd-chip--danger' : 'sd-chip--muted'">
            {{ type.spec.enabled === false ? "已停用" : "已启用" }}
          </span>
        </div>
        <div class="sd-help" style="margin-top: 4px">
          {{ fields.length }} 个字段 · {{ recordCount }} 条数据
        </div>
      </div>
      <div class="sd-row-gap">
        <VButton size="sm" @click="addField">
          <template #icon><RiAddLine /></template>
          新建字段
        </VButton>
        <VButton size="sm" type="primary" :loading="saving" @click="save">保存</VButton>
        <VButton size="sm" class="sd-danger-btn" @click="emit('delete')">删除类型</VButton>
      </div>
    </div>

    <VEmpty v-if="fields.length === 0" title="还没有字段" message="点击「新建字段」开始定义这个类型的数据形状" />

    <template v-else>
      <div class="sd-field-head">
        <span>#</span>
        <span>字段标识</span>
        <span>显示名</span>
        <span>控件类型</span>
        <span style="text-align: right">操作</span>
      </div>

      <template v-for="(field, index) in fields" :key="field._uid">
        <div class="sd-field-row">
          <span class="sd-field-order">{{ index + 1 }}</span>
          <div class="sd-field-key">{{ field.key }}</div>
          <div class="sd-field-label">{{ field.label }}</div>
          <span class="sd-chip" :class="chipClass(field.type)" :title="field.type">
            {{ fieldTypeLabel(field) }}
          </span>
          <div class="sd-table__actions">
            <VButton size="sm" @click="toggleConfig(index)">
              {{ expandedIndex === index ? "收起" : "配置" }}
            </VButton>
            <VButton size="sm" title="上移" @click="move(index, -1)">
              <template #icon><RiArrowUpLine /></template>
            </VButton>
            <VButton size="sm" title="下移" @click="move(index, 1)">
              <template #icon><RiArrowDownLine /></template>
            </VButton>
            <VButton size="sm" title="删除字段" class="sd-danger-btn" @click="removeField(index)">
              <template #icon><RiDeleteBinLine /></template>
            </VButton>
          </div>
        </div>

        <div v-if="expandedIndex === index" class="sd-field-config">
          <div>
            <div class="sd-config-label">字段标识 key</div>
            <input
              v-model="field.key"
              class="sd-input sd-mono"
              maxlength="40"
              :disabled="keyLocked(field)"
            />
            <div v-if="keyLocked(field)" class="sd-help">已有数据时不能改 key</div>
            <div v-else-if="recordCount > 0" class="sd-help">新字段可以自由命名</div>
          </div>
          <div>
            <div class="sd-config-label">显示名</div>
            <input v-model="field.label" class="sd-input" maxlength="60" />
          </div>
          <div>
            <div class="sd-config-label">控件类型</div>
            <select
              v-model="field.type"
              class="sd-select"
              @change="onTypeChange(field)"
            >
              <option v-for="type in FIELD_TYPES" :key="type" :value="type">
                {{ typeLabel(type) }}（{{ type }}）
              </option>
            </select>
            <div v-if="recordCount > 0" class="sd-help">
              修改控件类型不会转换已有数据
            </div>
          </div>
          <div>
            <div class="sd-config-label">默认值</div>
            <ListInput
              v-if="isListField(field)"
              v-model="field.defaultValue"
              :separator="field.listSeparator || '|'"
              :max-items="field.maxItems || 20"
              :item-type="listItemType(field)"
              :options="field.options || []"
            />
            <input
              v-else
              v-model="field.defaultValue"
              class="sd-input"
              placeholder="新建记录时自动带入"
            />
          </div>
          <div>
            <div class="sd-config-label">占位提示</div>
            <input v-model="field.placeholder" class="sd-input" />
          </div>
          <div>
            <div class="sd-config-label">字段说明</div>
            <input v-model="field.help" class="sd-input" />
          </div>

          <template v-if="usesSelect(field)">
            <div class="span-3">
              <div class="sd-config-label">选项（逗号或换行分隔）</div>
              <input
                class="sd-input"
                :value="optionsText(field)"
                @input="onOptionsInput(field, $event)"
              />
            </div>
          </template>

          <template v-if="isListField(field)">
            <div>
              <div class="sd-config-label">元素类型</div>
              <select
                v-model="field.itemType"
                class="sd-select"
                @change="onItemTypeChange(field)"
              >
                <option
                  v-for="itemType in LIST_ITEM_TYPES"
                  :key="itemType"
                  :value="itemType"
                >
                  {{ LIST_ITEM_TYPE_LABELS[itemType] }}（{{ itemType }}）
                </option>
              </select>
              <div v-if="recordCount > 0" class="sd-help">
                修改元素类型不会转换已有数据
              </div>
            </div>
            <div>
              <div class="sd-config-label">列表分隔符</div>
              <input
                v-model="field.listSeparator"
                class="sd-input sd-mono"
                maxlength="8"
                placeholder="|"
                :disabled="separatorLocked(field)"
              />
              <div v-if="separatorLocked(field)" class="sd-help">
                已有 {{ recordCount }} 条数据，分隔符不能修改
              </div>
            </div>
            <div>
              <div class="sd-config-label">最大条数</div>
              <input
                v-model.number="field.maxItems"
                class="sd-input"
                type="number"
                min="1"
                step="1"
                placeholder="20"
              />
              <div class="sd-help">留空默认 20</div>
            </div>
          </template>

          <template v-if="field.type === 'reference'">
            <div>
              <div class="sd-config-label">目标类型</div>
              <select
                v-model="field.refTypeSlug"
                class="sd-select"
                @change="onRefTypeChange(field)"
              >
                <option value="">请选择</option>
                <option
                  v-for="target in types.filter((item) => item.spec.slug !== type.spec.slug)"
                  :key="target.spec.slug"
                  :value="target.spec.slug"
                >
                  {{ target.spec.displayName }}（{{ target.spec.slug }}）
                  {{ target.spec.enabled === false ? " · 已停用" : "" }}
                </option>
              </select>
              <div v-if="recordCount > 0" class="sd-help">
                修改目标类型不会迁移已有引用
              </div>
            </div>
            <div>
              <div class="sd-config-label">展示字段</div>
              <select v-model="field.refDisplayField" class="sd-select">
                <option value="">默认（title / 记录名）</option>
                <option
                  v-for="targetField in targetFields(field.refTypeSlug)"
                  :key="targetField.key"
                  :value="targetField.key"
                >
                  {{ targetField.label }}（{{ targetField.key }}）
                </option>
                <option
                  v-if="field.refDisplayField && !targetFields(field.refTypeSlug).some((item) => item.key === field.refDisplayField)"
                  :value="field.refDisplayField"
                >
                  {{ field.refDisplayField }}（已失效）
                </option>
              </select>
            </div>
            <div>
              <div class="sd-config-label">允许多选</div>
              <div class="sd-switch-row" style="height: 34px">
                <VSwitch
                  :model-value="Boolean(field.multiple)"
                  @update:model-value="onMultipleToggle(field, $event)"
                />
                <span>{{ field.multiple ? "多选" : "单选" }}</span>
              </div>
            </div>
          </template>
        </div>
      </template>
    </template>

    <div class="sd-card__head" style="border-top: 1px solid #eaecf0; border-bottom: 0">
      <span class="sd-hint">删除字段会保留底层数据；重建同 key 的字段即可恢复。</span>
      <VButton size="sm" type="primary" :loading="saving" @click="save">保存字段</VButton>
    </div>
  </div>
</template>

<style scoped>
.sd-editor {
  min-width: 0;
}
</style>