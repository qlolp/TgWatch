package ru.tgwatch.wear

import ru.tgwatch.probe.WearSyncProtocol

/** Wear-side opt-in stub; standalone measurements remain authoritative when sync is off. */
internal object WearSyncConsumer {
    fun latest(): WearSyncProtocol.StatusSnapshot? = WearSyncProtocol.Transport.consume()
}