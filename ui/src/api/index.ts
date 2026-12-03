import { axiosInstance } from "@halo-dev/api-client";

const STANDARD_BASE = "/apis/show-data.halo.run/v1alpha1";
const CONSOLE_BASE = "/apis/console.api.show-data.halo.run/v1alpha1";
const PUBLIC_BASE = "/apis/api.show-data.halo.run/v1alpha1";

export interface Metadata {
  name: string;
  version?: number;
  creationTimestamp?: string;
  labels?: Record<string, string>;
  annotations?: Record<string, string>;
}

export interface FieldDef {
  key: string;
  label: string;
  type: string;
  /** Item type for list fields; legacy list_image implies image, defaults to text. */
  itemType?: string;
  defaultValue?: string;
  options?: string[];
  listSeparator?: string;
  maxItems?: number;
  placeholder?: string;
  help?: string;
  order?: number;
  refTypeSlug?: string;
  multiple?: boolean;
  refDisplayField?: string;
}

export interface ShowType {
  apiVersion?: string;
  kind?: string;
  metadata: Metadata;
  spec: {
    slug: string;
    displayName: string;
    description?: string;
    /** Console-only grouping label; empty/undefined means ungrouped. */
    group?: string;
    enabled?: boolean;
    /** Maximum record count; undefined/null means unlimited, 1 = single config. */
    maxRecords?: number | null;
    fields: FieldDef[];
  };
}

export interface ShowGroup {
  apiVersion?: string;
  kind?: string;
  metadata: Metadata;
  spec: {
    /** Also stored verbatim in ShowType.spec.group. */
    displayName: string;
    description?: string;
    /** Sort key; undefined/null sorts as 100. Lower values appear first. */
    order?: number | null;
  };
}

export interface ShowRecord {
  apiVersion?: string;
  kind?: string;
  metadata: Metadata;
  spec: {
    typeSlug: string;
    data: Record<string, string>;
    extras?: Record<string, string>;
    weight?: number;
    enabled?: boolean;
  };
}

export interface GroupDef {
  key: string;
  typeSlug: string;
  fields?: string[];
  limit?: number;
  defaultSort?: string;
}

export interface ShowEndpoint {
  apiVersion?: string;
  kind?: string;
  metadata: Metadata;
  spec: {
    path: string;
    mode?: string;
    typeSlug?: string;
    fields?: string[];
    groups?: GroupDef[];
    allowSort?: boolean;
    defaultSort?: string;
    maxLimit?: number;
    enabled?: boolean;
    description?: string;
  };
}

interface ListResult<T> {
  page: number;
  size: number;
  total: number;
  items: T[];
  hasNext: boolean;
}

export function errorMessage(error: unknown): string {
  const err = error as {
    response?: { data?: { message?: string; detail?: string; error?: string } };
    message?: string;
  };
  return (
    err?.response?.data?.message ??
    err?.response?.data?.detail ??
    err?.response?.data?.error ??
    err?.message ??
    "请求失败"
  );
}

async function listAllPages<T>(
  path: string,
  params: Record<string, unknown> = {}
): Promise<T[]> {
  const items: T[] = [];
  const size = 100;
  for (let page = 1; page <= 100; page += 1) {
    const { data } = await axiosInstance.get<ListResult<T>>(path, {
      params: { ...params, page, size },
    });
    items.push(...(data.items ?? []));
    if (!data.hasNext) {
      break;
    }
  }
  return items;
}

/* ------------------------------- types ------------------------------- */

export const listTypes = (): Promise<ShowType[]> =>
  listAllPages<ShowType>(`${STANDARD_BASE}/showtypes`);

export async function getType(name: string): Promise<ShowType> {
  const { data } = await axiosInstance.get<ShowType>(
    `${STANDARD_BASE}/showtypes/${encodeURIComponent(name)}`
  );
  return data;
}

export async function createType(type: ShowType): Promise<ShowType> {
  const { data } = await axiosInstance.post<ShowType>(
    `${CONSOLE_BASE}/types`,
    type
  );
  return data;
}

export async function updateType(type: ShowType): Promise<ShowType> {
  const { data } = await axiosInstance.put<ShowType>(
    `${CONSOLE_BASE}/types/${encodeURIComponent(type.metadata.name)}`,
    type
  );
  return data;
}

export function deleteType(name: string): Promise<void> {
  return axiosInstance.delete(
    `${CONSOLE_BASE}/types/${encodeURIComponent(name)}`
  );
}

/* ------------------------------- groups ------------------------------ */

export const listGroups = (): Promise<ShowGroup[]> =>
  listAllPages<ShowGroup>(`${STANDARD_BASE}/showgroups`);

export async function createGroup(group: ShowGroup): Promise<ShowGroup> {
  const { data } = await axiosInstance.post<ShowGroup>(
    `${CONSOLE_BASE}/groups`,
    group
  );
  return data;
}

export async function updateGroup(group: ShowGroup): Promise<ShowGroup> {
  const { data } = await axiosInstance.put<ShowGroup>(
    `${CONSOLE_BASE}/groups/${encodeURIComponent(group.metadata.name)}`,
    group
  );
  return data;
}

export function deleteGroup(name: string): Promise<void> {
  return axiosInstance.delete(
    `${CONSOLE_BASE}/groups/${encodeURIComponent(name)}`
  );
}

/* ------------------------------ records ------------------------------ */

export interface RecordPage {
  items: ShowRecord[];
  total: number;
  hasNext: boolean;
}

export async function listRecordPage(
  typeSlug: string,
  page = 1,
  size = 20
): Promise<RecordPage> {
  const { data } = await axiosInstance.get<ListResult<ShowRecord>>(
    `${STANDARD_BASE}/showrecords`,
    {
      params: {
        page,
        size,
        fieldSelector: `spec.typeSlug=${typeSlug}`,
      },
    }
  );
  return { items: data.items ?? [], total: data.total ?? 0, hasNext: data.hasNext };
}

export async function listRecords(typeSlug: string): Promise<ShowRecord[]> {
  return listAllPages<ShowRecord>(`${STANDARD_BASE}/showrecords`, {
    fieldSelector: `spec.typeSlug=${typeSlug}`,
  });
}

export async function countRecords(typeSlug: string): Promise<number> {
  const page = await listRecordPage(typeSlug, 1, 1);
  return page.total;
}

export async function createRecord(record: ShowRecord): Promise<ShowRecord> {
  const { data } = await axiosInstance.post<ShowRecord>(
    `${CONSOLE_BASE}/records`,
    record
  );
  return data;
}

export async function updateRecord(record: ShowRecord): Promise<ShowRecord> {
  const { data } = await axiosInstance.put<ShowRecord>(
    `${CONSOLE_BASE}/records/${encodeURIComponent(record.metadata.name)}`,
    record
  );
  return data;
}

export function deleteRecord(name: string): Promise<void> {
  return axiosInstance.delete(
    `${CONSOLE_BASE}/records/${encodeURIComponent(name)}`
  );
}

/* ----------------------------- endpoints ----------------------------- */

export const listEndpoints = (): Promise<ShowEndpoint[]> =>
  listAllPages<ShowEndpoint>(`${STANDARD_BASE}/showendpoints`);

export async function createEndpoint(endpoint: ShowEndpoint): Promise<ShowEndpoint> {
  const { data } = await axiosInstance.post<ShowEndpoint>(
    `${CONSOLE_BASE}/endpoints`,
    endpoint
  );
  return data;
}

export async function updateEndpoint(endpoint: ShowEndpoint): Promise<ShowEndpoint> {
  const { data } = await axiosInstance.put<ShowEndpoint>(
    `${CONSOLE_BASE}/endpoints/${encodeURIComponent(endpoint.metadata.name)}`,
    endpoint
  );
  return data;
}

export function deleteEndpoint(name: string): Promise<void> {
  return axiosInstance.delete(
    `${CONSOLE_BASE}/endpoints/${encodeURIComponent(name)}`
  );
}

/* ------------------------------- public ------------------------------ */

export interface PublicCallResult {
  status: number;
  statusText: string;
  durationMs: number;
  data: unknown;
  headers: Record<string, string>;
}

/**
 * Calls the public route without the console session on purpose: the tester is
 * supposed to prove that an anonymous visitor gets the response, not that the
 * current admin can. The console axios client would silently attach the admin
 * cookie and hide permission mistakes.
 */
export async function callPublicEndpoint(
  path: string,
  params: Record<string, string>
): Promise<PublicCallResult> {
  const query = new URLSearchParams(params).toString();
  const url = `${PUBLIC_BASE}/showData/${encodeURIComponent(path)}${
    query ? `?${query}` : ""
  }`;
  const started = performance.now();
  const controller = new AbortController();
  const timer = window.setTimeout(() => controller.abort(), 10000);
  try {
    const response = await fetch(url, {
      credentials: "omit",
      headers: { Accept: "application/json" },
      signal: controller.signal,
    });
    const text = await response.text();
    let data: unknown = null;
    if (text) {
      try {
        data = JSON.parse(text);
      } catch {
        data = text;
      }
    }
    const headers: Record<string, string> = {};
    response.headers.forEach((value, key) => {
      headers[key.toLowerCase()] = value;
    });
    return {
      status: response.status,
      statusText: response.statusText,
      durationMs: Math.round(performance.now() - started),
      data,
      headers,
    };
  } catch (error) {
    if ((error as { name?: string }).name === "AbortError") {
      throw new Error("请求超时（10 秒）");
    }
    throw error;
  } finally {
    window.clearTimeout(timer);
  }
}

/* ------------------------------- helpers ----------------------------- */

export function typeMetadataName(slug: string): string {
  return `type-${slug}`;
}

export function endpointMetadataName(path: string): string {
  return `ep-${path.toLowerCase()}`;
}

export function recordMetadataName(): string {
  return `rec-${Math.random().toString(16).slice(2, 10)}`;
}

export function newType(slug: string, displayName: string): ShowType {
  return {
    apiVersion: "show-data.halo.run/v1alpha1",
    kind: "ShowType",
    metadata: { name: typeMetadataName(slug) },
    spec: { slug, displayName, enabled: true, fields: [] },
  };
}

export function newGroup(displayName: string): ShowGroup {
  return {
    apiVersion: "show-data.halo.run/v1alpha1",
    kind: "ShowGroup",
    metadata: {
      name: `group-${Math.random().toString(16).slice(2, 10)}`,
    },
    spec: { displayName },
  };
}

export function newRecord(typeSlug: string): ShowRecord {
  return {
    apiVersion: "show-data.halo.run/v1alpha1",
    kind: "ShowRecord",
    metadata: { name: recordMetadataName() },
    spec: { typeSlug, data: {}, extras: {}, weight: 100, enabled: true },
  };
}

export function newEndpoint(path: string): ShowEndpoint {
  return {
    apiVersion: "show-data.halo.run/v1alpha1",
    kind: "ShowEndpoint",
    metadata: { name: endpointMetadataName(path) },
    spec: {
      path,
      mode: "single",
      allowSort: true,
      defaultSort: "weight.asc",
      maxLimit: 100,
      enabled: true,
    },
  };
}