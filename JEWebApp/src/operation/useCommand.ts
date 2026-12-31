/* SPDX-License-Identifier: GPL-3.0-only
 * Copyright (C) 2026 Sun and Charge Germany GmbH */
import { computed, onBeforeUnmount, ref, shallowRef } from 'vue'
import { cancelCommand, loadCommand, sendCommand, type CommandRequest, type ControlPoint, type DeviceCommand } from '../api/operation'
import type { HttpClient } from '../api/http'
import { isFinal, operationError, operationErrorText, pollCommand, type OperationError } from './operation'

type Translate = (key: string, values?: Record<string, unknown>) => string

/**
 * Sending a command to a control point and following it (tender point 14): POST, then GET every second until the
 * command is final; "Abbrechen" while PENDING. Used by the cards of "Bedienung" and the dashboard input widgets.
 * A refusal keeps the parsed error (`refusal`, e.g. OPEN_COMMAND with the open command, which is then followed).
 */
export function useCommand(options: {
  http: Pick<HttpClient, 'get' | 'post' | 'delete'>
  t: Translate
  locale: () => string
  /** called once a command is final (reload the points) */
  onFinal?: (command: DeviceCommand) => void
}) {
  const command = shallowRef<DeviceCommand | null>(null)
  const error = ref<string | null>(null)
  const refusal = shallowRef<OperationError | null>(null)
  const sending = ref(false)
  const cancelling = ref(false)
  let stopped = false
  let following = 0

  const open = computed(() => !!command.value && !isFinal(command.value))

  async function follow(start: DeviceCommand): Promise<DeviceCommand> {
    const mine = ++following
    command.value = start
    const end = await pollCommand((id) => loadCommand(options.http, id), start, {
      onUpdate: (c) => {
        if (mine === following && !stopped) command.value = c
      },
      stopped: () => stopped || mine !== following,
    })
    if (mine === following && !stopped && isFinal(end)) options.onFinal?.(end)
    return end
  }

  /** Sends the value; resolves with the final command (or null if refused / failed). */
  async function send(point: Pick<ControlPoint, 'id' | 'min' | 'max' | 'step' | 'valueType' | 'labels' | 'unit'>, body: CommandRequest): Promise<DeviceCommand | null> {
    if (sending.value || open.value) return null
    sending.value = true
    error.value = null
    refusal.value = null
    let started: DeviceCommand | null = null
    try {
      started = await sendCommand(options.http, point.id, body, options.locale())
    } catch (e) {
      refusal.value = operationError(e)
      error.value = operationErrorText(e, options.t, options.locale(), point)
      /* another user's open command: show its progress as well */
      if (refusal.value?.code === 'OPEN_COMMAND' && refusal.value.command && !isFinal(refusal.value.command)) void follow(refusal.value.command)
      return null
    } finally {
      sending.value = false
    }
    return follow(started)
  }

  /** Follows a command that is already open (e.g. the point's `openCommand` after loading the page). */
  function watchOpen(c: DeviceCommand | null | undefined) {
    if (!c || isFinal(c) || (command.value && command.value.id === c.id && open.value)) return
    void follow(c)
  }

  async function cancel(): Promise<void> {
    const c = command.value
    if (!c || isFinal(c) || cancelling.value) return
    cancelling.value = true
    error.value = null
    try {
      const answer = await cancelCommand(options.http, c.id)
      if (answer && typeof answer === 'object' && typeof answer.id === 'number') {
        following++
        command.value = answer
        if (isFinal(answer)) options.onFinal?.(answer)
      }
    } catch (e) {
      const err = operationError(e)
      error.value = operationErrorText(e, options.t, options.locale())
      if (err?.command) command.value = err.command
    } finally {
      cancelling.value = false
    }
  }

  function reset() {
    following++
    command.value = null
    error.value = null
    refusal.value = null
  }

  onBeforeUnmount(() => {
    stopped = true
  })

  return { command, error, refusal, sending, cancelling, open, send, cancel, watchOpen, reset }
}
