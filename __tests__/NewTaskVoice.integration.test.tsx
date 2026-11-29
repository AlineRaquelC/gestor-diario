jest.mock('@react-native-async-storage/async-storage', () => ({
  getItem: jest.fn(async () => null),
  setItem: jest.fn(async () => undefined),
}));

import React from 'react';
import { Alert, PermissionsAndroid, Platform, Text, TextInput } from 'react-native';
import TestRenderer, { act } from 'react-test-renderer';
import NewTaskScreen from '../src/screens/NewTaskScreen';
import { useTasks } from '../src/context/TaskContext';
import { useProjects } from '../src/context/ProjectContext';
import voice from '../specs/NativeTaskVoice';

const mockNavigation = { goBack: jest.fn(), addListener: jest.fn(() => jest.fn()) };
jest.mock('@react-navigation/native', () => ({ useNavigation: () => mockNavigation }));
jest.mock('react-native-safe-area-context', () => ({
  SafeAreaView: require('react-native').View,
}));
jest.mock('@react-native-community/datetimepicker', () => () => null);
jest.mock('../src/context/TaskContext', () => ({ useTasks: jest.fn() }));
jest.mock('../src/context/ProjectContext', () => ({ useProjects: jest.fn() }));
jest.mock('../specs/NativeTaskVoice', () => ({
  isAvailable: jest.fn(), start: jest.fn(), cancel: jest.fn(),
  isOnlineAvailable: jest.fn(), startOnline: jest.fn(),
  isVoskAvailable: jest.fn(), startVosk: jest.fn(), finishVosk: jest.fn(),
}));

const native = jest.mocked(voice!);
const create = jest.fn();
let renderer: TestRenderer.ReactTestRenderer;
let permission: jest.SpyInstance;

function control(label: string) {
  return renderer.root.findAll(node => typeof node.props.onPress === 'function'
    && (node.props.accessibilityLabel === label
      || node.findAllByType(Text).some(text => text.props.children === label)))[0];
}

function input(label: string) {
  return renderer.root.findAllByType(TextInput).find(node => node.props.accessibilityLabel === label)!;
}

function visible(text: string) {
  return renderer.root.findAllByType(Text).some(node => node.props.children === text);
}

async function press(label: string) {
  await act(async () => {await control(label).props.onPress();});
}

async function type(label: string, value: string) {
  await act(async () => input(label).props.onChangeText(value));
}

beforeEach(async () => {
  jest.useFakeTimers({now: new Date(2026, 10, 27, 12)});
  jest.clearAllMocks();
  jest.replaceProperty(Platform, 'OS', 'android');
  jest.spyOn(Alert, 'alert').mockImplementation(() => undefined);
  permission = jest.spyOn(PermissionsAndroid, 'request').mockResolvedValue(PermissionsAndroid.RESULTS.GRANTED);
  native.isAvailable.mockResolvedValue(true);
  native.start.mockResolvedValue('Entregar trabalho na segunda-feira, prioridade alta');
  native.cancel.mockResolvedValue(undefined);
  create.mockResolvedValue({cacheSaved: true, scheduling: {state: 'not_required'}});
  jest.mocked(useTasks).mockReturnValue({addTask: create} as unknown as ReturnType<typeof useTasks>);
  jest.mocked(useProjects).mockReturnValue({
    projects: [{id: 'project-a', name: 'Geral'}],
  } as ReturnType<typeof useProjects>);
  await act(async () => {renderer = TestRenderer.create(<NewTaskScreen />);});
});

afterEach(async () => {
  await act(async () => renderer.unmount());
  jest.restoreAllMocks();
  jest.useRealTimers();
});

test('uses edited text to populate the canonical form, saves once only after explicit confirmation', async () => {
  expect(permission).not.toHaveBeenCalled();
  await type('Título', 'Rascunho manual');
  await type('Descrição', 'Descrição preservada');
  await press('Criar por voz');
  expect(input('Título').props.value).toBe('Rascunho manual');
  expect(create).not.toHaveBeenCalled();

  await type('Transcrição', 'Entregar trabalho na segunda-feira prioridade média');
  await press('Interpretar e preencher');
  expect(input('Título').props.value).toBe('Entregar trabalho');
  expect(create).not.toHaveBeenCalled();

  const save = control('Criar tarefa').props.onPress;
  await act(async () => {
    await Promise.all([save(), save()]);
  });
  expect(create).toHaveBeenCalledTimes(1);
  expect(create).toHaveBeenCalledWith(expect.objectContaining({
    title: 'Entregar trabalho',
    description: 'Descrição preservada',
    priority: 'medium',
    dueDate: new Date(2026, 10, 30).toISOString(),
    projectId: 'project-a',
  }));
});

test('unavailable service preserves manual editing and skips the permission request', async () => {
  native.isAvailable.mockResolvedValue(false);
  await press('Criar por voz');
  expect(permission).not.toHaveBeenCalled();
  expect(native.start).not.toHaveBeenCalled();
  await type('Título', 'Criação manual');
  await press('Criar tarefa');
  expect(create).toHaveBeenCalledTimes(1);
});

test('denied permission leaves the draft intact', async () => {
  permission.mockResolvedValue(PermissionsAndroid.RESULTS.DENIED);
  await type('Título', 'Rascunho');
  await press('Criar por voz');
  expect(native.start).not.toHaveBeenCalled();
  expect(input('Título').props.value).toBe('Rascunho');
  expect(visible('Microfone não autorizado. Você pode continuar digitando.')).toBe(true);
});

test.each(['Nenhuma transcrição reconhecida.', 'O modelo de português do Brasil está indisponível.'])(
  'preserves the previous transcript and draft on native error: %s',
  async message => {
    await press('Criar por voz');
    await type('Título', 'Rascunho');
    native.start.mockRejectedValueOnce(new Error(message));
    await press('Criar por voz');
    expect(input('Transcrição').props.value).toBe('Entregar trabalho na segunda-feira, prioridade alta');
    expect(input('Título').props.value).toBe('Rascunho');
    expect(visible(message)).toBe(true);
    expect(create).not.toHaveBeenCalled();
  },
);

test('blocks concurrent captures and discards a result that arrives after cancellation', async () => {
  await press('Criar por voz');
  const first = input('Transcrição').props.value;
  let late!: (value: string) => void;
  native.start.mockReturnValueOnce(new Promise(resolve => {late = resolve;}));
  const start = control('Criar por voz').props.onPress;
  await act(async () => {
    start();
    start();
  });
  expect(native.start).toHaveBeenCalledTimes(2);
  expect(control('Cancelar captura')).toBeDefined();
  await press('Cancelar captura');
  await act(async () => late('Resultado descartado'));
  expect(native.cancel).toHaveBeenCalledTimes(1);
  expect(input('Transcrição').props.value).toBe(first);
  expect(create).not.toHaveBeenCalled();

  native.start.mockResolvedValueOnce('Comprar pão amanhã');
  await press('Criar por voz');
  expect(input('Transcrição').props.value).toBe('Comprar pão amanhã');
  expect(create).not.toHaveBeenCalled();
});

test('clearing the transcript leaves the form unchanged on interpretation', async () => {
  await type('Título', 'Rascunho');
  await press('Criar por voz');
  await type('Transcrição', '  ');
  await press('Interpretar e preencher');
  expect(visible('Informe uma transcrição para interpretar.')).toBe(true);
  expect(input('Título').props.value).toBe('Rascunho');
  expect(create).not.toHaveBeenCalled();
});

function useApi30() {
  jest.spyOn(Platform, 'Version', 'get').mockReturnValue(30);
  native.isAvailable.mockResolvedValue(false);
  native.isOnlineAvailable.mockResolvedValue(true);
}

test('API 30 asks for consent per online capture before requesting the microphone', async () => {
  useApi30();
  native.startOnline
    .mockResolvedValueOnce('Comprar pão amanhã')
    .mockResolvedValueOnce('Estudar engenharia de software amanhã, prioridade alta');

  await press('Criar por voz');
  expect(permission).not.toHaveBeenCalled();
  expect(native.startOnline).not.toHaveBeenCalled();
  await press('Continuar digitando');
  expect(control('Autorizar voz online')).toBeUndefined();

  await press('Criar por voz');
  await press('Autorizar voz online');
  expect(input('Transcrição').props.value).toBe('Comprar pão amanhã');
  await press('Criar por voz');
  expect(native.startOnline).toHaveBeenCalledTimes(1);
  await press('Autorizar voz online');
  expect(input('Transcrição').props.value).toBe('Estudar engenharia de software amanhã, prioridade alta');
  expect(native.startOnline).toHaveBeenCalledTimes(2);
  expect(native.start).not.toHaveBeenCalled();
  expect(create).not.toHaveBeenCalled();
});

test('API 30 rechecks availability after consent and skips the microphone if offline', async () => {
  useApi30();
  await press('Criar por voz');
  native.isOnlineAvailable.mockResolvedValue(false);
  await press('Autorizar voz online');
  expect(permission).not.toHaveBeenCalled();
  expect(native.startOnline).not.toHaveBeenCalled();
  expect(visible('O reconhecimento online precisa de internet e de um serviço de voz disponível. Você pode digitar a tarefa.')).toBe(true);
});

test.each([true, false])('API 31+ stays on-device when local availability is %s', async localAvailable => {
  jest.spyOn(Platform, 'Version', 'get').mockReturnValue(34);
  native.isAvailable.mockResolvedValue(localAvailable);
  native.isOnlineAvailable.mockResolvedValue(true);
  await press('Criar por voz');

  expect(native.isOnlineAvailable).not.toHaveBeenCalled();
  expect(native.startOnline).not.toHaveBeenCalled();
  expect(control('Autorizar voz online')).toBeUndefined();
  expect(native.start).toHaveBeenCalledTimes(localAvailable ? 1 : 0);
  expect(permission).toHaveBeenCalledTimes(localAvailable ? 1 : 0);
});

test('Vosk produces one editable transcript and uses the canonical parser without saving', async () => {
  useApi30();
  await act(async () => renderer.update(<NewTaskScreen />));
  native.isVoskAvailable.mockResolvedValue(true);
  let complete!: (text: string) => void;
  native.startVosk.mockImplementationOnce(onReady => {
    onReady();
    return new Promise(resolve => {complete = resolve;});
  });
  native.finishVosk.mockImplementationOnce(async () => {complete('comprar pão amanhã prioridade alta');});
  await act(async () => {control('Criar por voz offline').props.onPress();});
  expect(control('Concluir captura')).toBeDefined();
  expect(native.startOnline).not.toHaveBeenCalled();
  expect(native.start).not.toHaveBeenCalled();
  await press('Concluir captura');
  expect(input('Transcrição').props.value).toBe('comprar pão amanhã prioridade alta');
  await type('Transcrição', 'Comprar pão amanhã\u200B, prioridade alta');
  await press('Interpretar e preencher');
  expect(input('Título').props.value).toBe('Comprar pão');
  expect(visible('28/11/2026')).toBe(true);
  expect(create).not.toHaveBeenCalled();
});

test('Vosk cancellation during loading discards late output and preserves the previous transcript', async () => {
  await press('Criar por voz');
  const prior = input('Transcrição').props.value;
  useApi30();
  await act(async () => renderer.update(<NewTaskScreen />));
  native.isVoskAvailable.mockResolvedValue(true);
  let complete!: (text: string) => void;
  let ready!: () => void;
  native.startVosk.mockImplementationOnce(onReady => {
    ready = onReady;
    return new Promise(resolve => {complete = resolve;});
  });
  await act(async () => {control('Criar por voz offline').props.onPress();});
  expect(control('Concluir captura')).toBeUndefined();
  await press('Cancelar captura');
  await act(async () => {ready(); complete('Resultado atrasado');});
  expect(input('Transcrição').props.value).toBe(prior);
  expect(control('Concluir captura')).toBeUndefined();
  expect(native.startOnline).not.toHaveBeenCalled();
  expect(create).not.toHaveBeenCalled();
});

test('missing Vosk model skips permission and leaves the online path behind its own consent', async () => {
  useApi30();
  await act(async () => renderer.update(<NewTaskScreen />));
  native.isVoskAvailable.mockResolvedValue(false);
  await press('Criar por voz offline');
  expect(permission).not.toHaveBeenCalled();
  expect(native.startVosk).not.toHaveBeenCalled();
  expect(native.startOnline).not.toHaveBeenCalled();
  expect(control('Autorizar voz online')).toBeUndefined();
  await press('Criar por voz');
  expect(control('Autorizar voz online')).toBeDefined();
  expect(native.startOnline).not.toHaveBeenCalled();
});
