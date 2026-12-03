<script lang="ts" setup>
import { computed, ref, watch } from "vue";
import { Toast } from "@halo-dev/components";
import RiCloseLine from "~icons/ri/close-line";

const props = withDefaults(
  defineProps<{
    modelValue?: string;
    separator?: string;
    maxItems?: number;
    /** Effective item type; legacy list_image callers pass "image". */
    itemType?: string;
    /** Options for itemType=select. */
    options?: string[];
  }>(),
  { modelValue: "", separator: "|", maxItems: 20, itemType: "text", options: () => [] }
);

const emit = defineEmits<{ "update:modelValue": [value: string] }>();

const separator = computed(() =>
  props.separator && props.separator.length > 0 ? props.separator : "|"
);
const itemType = computed(() => props.itemType || "text");
const isBoolean = computed(() => itemType.value === "boolean");
const isSelect = computed(
  () => itemType.value === "select" && props.options.length > 0
);
const draftType = computed(() => {
  if (isBoolean.value || isSelect.value) {
    return "select";
  }
  if (itemType.value === "number") {
    return "number";
  }
  if (itemType.value === "date") {
    return "date";
  }
  return "text";
});

const items = ref<string[]>([]);
/** Vue casts v-model to a number for `type="number"`, so accept both. */
const draft = ref<string | number>("");

function parse(raw: string): string[] {
  if (!raw) {
    return [];
  }
  return raw
    .split(separator.value)
    .map((item) => item.trim())
    .filter((item) => item.length > 0);
}

watch(
  () => [props.modelValue, separator.value] as const,
  () => {
    items.value = parse(props.modelValue ?? "");
  },
  { immediate: true }
);

function commit() {
  emit("update:modelValue", items.value.join(separator.value));
}

function isCalendarDate(value: string): boolean {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(value)) {
    return false;
  }
  const year = Number(value.slice(0, 4));
  const month = Number(value.slice(5, 7));
  const day = Number(value.slice(8, 10));
  // JavaScript normalizes 2024-02-30 to March; round-trip to reject it like
  // LocalDate.parse does on the server.
  const date = new Date(0);
  date.setUTCHours(0, 0, 0, 0);
  date.setUTCFullYear(year, month - 1, day);
  return (
    date.getUTCFullYear() === year &&
    date.getUTCMonth() === month - 1 &&
    date.getUTCDate() === day
  );
}

function check(value: string): string | null {
  switch (itemType.value) {
    case "number":
      // Match BigDecimal syntax so the UI cannot accept values the server rejects.
      return /^[+-]?(\d+(\.\d*)?|\.\d+)([eE][+-]?\d+)?$/.test(value)
        ? null
        : "必须是数字";
    case "date":
      return isCalendarDate(value) ? null : "必须是合法日期";
    case "boolean":
      return value === "true" || value === "false" ? null : "必须是 true 或 false";
    case "select":
      return props.options.length === 0 || props.options.includes(value)
        ? null
        : "必须在选项列表中";
    default:
      return null;
  }
}

function addValue(raw: string | number): boolean {
  let value = String(raw ?? "").trim();
  if (!value) {
    return false;
  }
  if (itemType.value === "boolean") {
    value = value.toLowerCase();
  }
  if (value.includes(separator.value)) {
    Toast.warning(`单项内容不能包含分隔符「${separator.value}」`);
    return false;
  }
  if (items.value.length >= (props.maxItems || 20)) {
    Toast.warning(`最多 ${props.maxItems || 20} 项`);
    return false;
  }
  const reason = check(value);
  if (reason) {
    Toast.warning(reason);
    return false;
  }
  items.value.push(value);
  commit();
  return true;
}

function add() {
  if (addValue(draft.value)) {
    draft.value = "";
  }
}

function addChosen() {
  addValue(draft.value);
  draft.value = "";
}

function onInputChange() {
  if (draftType.value === "date") {
    add();
  }
}

function remove(index: number) {
  items.value.splice(index, 1);
  commit();
}

function formatItem(item: string): string {
  if (isBoolean.value) {
    return item === "true" ? "是" : "否";
  }
  return item;
}
</script>

<template>
  <div class="sd-list">
    <span v-for="(item, index) in items" :key="`${item}-${index}`" class="sd-list__item">
      <span
        v-if="itemType === 'color' && /^#[0-9a-f]{6}$/i.test(item)"
        class="sd-list__swatch"
        :style="{ background: item }"
      />
      {{ formatItem(item) }}
      <button type="button" class="sd-list__remove" @click="remove(index)">
        <RiCloseLine />
      </button>
    </span>

    <select
      v-if="draftType === 'select'"
      v-model="draft"
      class="sd-list__input"
      @change="addChosen"
    >
      <option value="">选择后添加</option>
      <template v-if="isBoolean">
        <option value="true">是</option>
        <option value="false">否</option>
      </template>
      <template v-else>
        <option v-for="option in options" :key="option" :value="option">
          {{ option }}
        </option>
      </template>
    </select>

    <input
      v-else
      v-model="draft"
      class="sd-list__input"
      :type="draftType"
      :step="draftType === 'number' ? 'any' : undefined"
      :placeholder="`输入后回车添加，最多 ${maxItems || 20} 项`"
      @keydown.enter.prevent="add"
      @blur="add"
      @change="onInputChange"
    />
  </div>
</template>

<style scoped>
.sd-list {
  min-height: 34px;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  padding: 4px 7px;
  border: 1px solid #d8dce5;
  border-radius: 4px;
  background: #fff;
}

.sd-list:focus-within {
  border-color: rgb(var(--colors-primary, 76 203 160));
  box-shadow: 0 0 0 3px rgb(var(--colors-primary, 76 203 160) / 10%);
}

.sd-list__item {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 23px;
  padding: 0 7px;
  border-radius: 4px;
  background: rgb(var(--colors-primary, 76 203 160) / 10%);
  color: #0b6b50;
  font-size: 11.5px;
  font-weight: 600;
}

.sd-list__swatch {
  width: 10px;
  height: 10px;
  border-radius: 2px;
  border: 1px solid rgb(0 0 0 / 12%);
}

.sd-list__remove {
  border: 0;
  background: transparent;
  padding: 0;
  cursor: pointer;
  color: #7fc9b0;
  display: grid;
  place-items: center;
}

.sd-list__remove svg {
  width: 11px;
  height: 11px;
}

.sd-list__input {
  flex: 1;
  min-width: 120px;
  border: 0;
  outline: none;
  font: inherit;
  font-size: 12.5px;
  padding: 2px;
  background: transparent;
  color: #111827;
}
</style>