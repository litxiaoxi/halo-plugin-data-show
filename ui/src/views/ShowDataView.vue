<script lang="ts" setup>
import { computed } from "vue";
import { useRoute, useRouter } from "vue-router";
import { VPageHeader } from "@halo-dev/components";
import RiDatabase2Line from "~icons/ri/database-2-line";
import TypesPanel from "@/components/TypesPanel.vue";
import RecordsPanel from "@/components/RecordsPanel.vue";
import EndpointsPanel from "@/components/EndpointsPanel.vue";

const route = useRoute();
const router = useRouter();

const tabs = [
  { key: "types", label: "类型与字段", name: "ShowDataType" },
  { key: "records", label: "数据条目", name: "ShowDataRecord" },
  { key: "endpoints", label: "接口", name: "ShowDataEndpoint" },
] as const;

const active = computed(() => {
  if (route.name === "ShowDataRecord") {
    return "records";
  }
  if (route.name === "ShowDataEndpoint") {
    return "endpoints";
  }
  return "types";
});

function go(name: string) {
  if (route.name !== name) {
    router.push({ name });
  }
}
</script>

<template>
  <VPageHeader title="数据展示">
    <template #icon>
      <RiDatabase2Line class="sd-page-icon" />
    </template>
    <template #actions>
      <span class="sd-hint sd-header-hint">类型、字段、条目与公开接口都由数据配置</span>
    </template>
  </VPageHeader>

  <div class="sd-page">
    <div class="sd-tabs">
      <button
        v-for="tab in tabs"
        :key="tab.key"
        class="sd-tab"
        :class="{ active: active === tab.key }"
        type="button"
        @click="go(tab.name)"
      >
        {{ tab.label }}
      </button>
      <span class="sd-tabs__hint">新增字段无需重装插件</span>
    </div>

    <TypesPanel v-if="active === 'types'" />
    <RecordsPanel v-else-if="active === 'records'" />
    <EndpointsPanel v-else />
  </div>
</template>

<style scoped>
.sd-page-icon {
  width: 20px;
  height: 20px;
}
</style>