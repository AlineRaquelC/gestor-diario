import type { TurboModule } from 'react-native';
import { TurboModuleRegistry } from 'react-native';

export interface Spec extends TurboModule {
  isAvailable(): Promise<boolean>;
  start(): Promise<string>;
  isOnlineAvailable(): Promise<boolean>;
  startOnline(): Promise<string>;
  isVoskAvailable(): Promise<boolean>;
  startVosk(onReady: () => void): Promise<string>;
  finishVosk(): Promise<void>;
  cancel(): Promise<void>;
}

export default TurboModuleRegistry.get<Spec>('NativeTaskVoice');
