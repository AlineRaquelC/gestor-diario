package com.gerenciadortarefas

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoskTaskRecognizerSessionTest {
  @Test fun finishStopsListeningWithoutCancelling() {
    val session = VoskTaskRecognizer.Session()
    assertTrue(session.listening)
    session.finish()
    session.finish()
    assertFalse(session.listening)
    assertFalse(session.cancelled)
  }

  @Test fun cancellationWinsOverFinishInEitherOrder() {
    val duringFinalization = VoskTaskRecognizer.Session()
    duringFinalization.finish()
    duringFinalization.cancel()
    assertTrue(duringFinalization.cancelled)

    val beforeFinalization = VoskTaskRecognizer.Session()
    beforeFinalization.cancel()
    beforeFinalization.finish()
    assertTrue(beforeFinalization.cancelled)
    assertFalse(beforeFinalization.listening)
  }
}
