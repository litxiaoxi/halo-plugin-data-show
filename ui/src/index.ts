import { definePlugin } from "@halo-dev/ui-shared";
import { markRaw } from "vue";
import RiDatabase2Line from "~icons/ri/database-2-line";
import "./styles/console.css";

const view = () => import("./views/ShowDataView.vue");

export default definePlugin({
  components: {},
  routes: [
    {
      parentName: "Root",
      route: {
        path: "/show-data/types",
        name: "ShowDataType",
        component: view,
        meta: {
          title: "数据展示",
          permissions: ["plugin:show-data:manage"],
          searchable: true,
          menu: {
            name: "数据展示",
            group: "content",
            icon: markRaw(RiDatabase2Line),
            priority: 30,
          },
        },
      },
    },
    {
      parentName: "Root",
      route: {
        path: "/show-data/records",
        name: "ShowDataRecord",
        component: view,
        meta: {
          title: "数据条目",
          permissions: ["plugin:show-data:manage"],
        },
      },
    },
    {
      parentName: "Root",
      route: {
        path: "/show-data/endpoints",
        name: "ShowDataEndpoint",
        component: view,
        meta: {
          title: "接口",
          permissions: ["plugin:show-data:manage"],
        },
      },
    },
  ],
  extensionPoints: {},
});