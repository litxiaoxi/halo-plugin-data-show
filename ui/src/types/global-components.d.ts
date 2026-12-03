/**
 * Components registered globally by the Halo console host.
 * Declaring them keeps `vue-tsc` from rejecting templates that use them.
 */
declare module "vue" {
  export interface GlobalComponents {
    FormKit: any;
    SearchInput: any;
    FilterDropdown: any;
    AttachmentSelectorModal: any;
  }
}

export {};