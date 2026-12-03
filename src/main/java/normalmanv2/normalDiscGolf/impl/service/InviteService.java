package normalmanv2.normalDiscGolf.impl.service;

import normalmanv2.normalDiscGolf.common.invite.Invite;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class InviteService {

    private final Map<UUID, Set<Invite>> invites;

    public InviteService() {
        this.invites = new ConcurrentHashMap<>();
    }

    public void createInvite(UUID inviter, UUID invitee, Duration duration) {
        Instant expiryTime = Instant.now().plus(duration);
        Invite invite = new Invite(invitee, inviter, expiryTime);

        this.invites.computeIfAbsent(invitee, id ->
                ConcurrentHashMap.newKeySet()).add(invite);
    }

    public Optional<Invite> consumeInvite(UUID invitee) {
        Set<Invite> inviteSet = this.invites.get(invitee);
        if (inviteSet == null) {
            return Optional.empty();
        }

        inviteSet.removeIf(Invite::isExpired);
        Optional<Invite> inviteOpt = inviteSet.stream().findFirst();
        if (inviteOpt.isEmpty()) {
            this.invites.remove(invitee);
            return Optional.empty();
        }

        inviteSet.remove(inviteOpt.get());
        if (inviteSet.isEmpty()) {
            this.invites.remove(invitee);
        }
        return inviteOpt;
    }

    public boolean rejectInvite(UUID invitee) {
        return this.invites.remove(invitee) != null;
    }
}
