import { useSyncExternalStore } from 'react';

let displayOptions = {};
const listeners = new Set();

export function setObsDisplayOptions(options) {
  displayOptions = options || {};
  listeners.forEach(listener => listener());
}

function subscribe(listener) {
  listeners.add(listener);
  return () => listeners.delete(listener);
}

export default function useObsDisplayOption(option) {
  return useSyncExternalStore(subscribe, () => displayOptions[option] === true);
}
