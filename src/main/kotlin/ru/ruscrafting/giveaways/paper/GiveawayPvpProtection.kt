package ru.ruscrafting.giveaways.paper

import ru.ruscrafting.giveaways.domain.GiveawayRecord
import ru.ruscrafting.giveaways.domain.GiveawayStatus
import java.util.UUID

object GiveawayPvpProtection {
    fun isProtected(records: Collection<GiveawayRecord>, serverId: String, playerId: UUID): Boolean {
        val id = playerId.toString()
        return records.any { record ->
            record.serverId == serverId &&
                (record.status == GiveawayStatus.OPEN || record.status == GiveawayStatus.DRAWING) &&
                (record.hostId == id || record.hasParticipant(id))
        }
    }
}
