package uk.co.refereesync.integration;

import java.util.Objects;

/**
 * Integration seam for a cooperating Whistle implementation.
 * This is our interface, NOT Whistle's SDK or HTTP schema. Implement Gateway
 * in the owning app using its authenticated API and its own serializers.
 * Call from a worker, not the match engine or Android main thread.
 */
public final class WhistleMatchAdapter {
    public interface Gateway {
        void linkDevice(String matchCode)throws Exception;
        void shareMatch(MatchSnapshot match)throws Exception;
        void updateMatch(MatchSnapshot match,String action)throws Exception;
        void updateMatchState(MatchSnapshot match,String action)throws Exception;
    }
    private final Gateway gateway;
    private String lastMatch;
    private long lastRevision=-1;
    public WhistleMatchAdapter(Gateway gateway){this.gateway=Objects.requireNonNull(gateway);}
    /** Explicit user/app actions; never invoked automatically by the lab. */
    public synchronized void linkDevice(String matchCode)throws Exception{
        if(matchCode==null||matchCode.trim().isEmpty())throw new IllegalArgumentException("Match code required");
        gateway.linkDevice(matchCode);
    }
    /** Link an existing vendor match to this local match identity. The gateway
     * owns the vendor match-code mapping and must persist it if required. */
    public synchronized void linkDevice(String localMatchId,String matchCode)throws Exception{
        if(localMatchId==null||localMatchId.isEmpty())throw new IllegalArgumentException("Local match ID required");
        linkDevice(matchCode);lastMatch=localMatchId;lastRevision=-1;
    }
    public synchronized void shareMatch(MatchSnapshot match)throws Exception{
        gateway.shareMatch(Objects.requireNonNull(match));lastMatch=match.matchId;lastRevision=match.revision;
    }
    public synchronized void updateMatch(MatchSnapshot match,String action)throws Exception{
        validate(match,action);requireLinked(match);gateway.updateMatch(match,action);
    }
    /**
     * Sends an authoritative snapshot, suppressing repeated/stale revisions in
     * this adapter instance. A failed call is not marked delivered. The host
     * app must provide durable retry/idempotency across process restarts.
     */
    public synchronized boolean updateMatchState(MatchSnapshot match,String action)throws Exception{
        validate(match,action);requireLinked(match);
        if(match.revision<=lastRevision)return false;
        gateway.updateMatchState(match,action);
        lastMatch=match.matchId;lastRevision=match.revision;return true;
    }
    private void requireLinked(MatchSnapshot match){
        if(!match.matchId.equals(lastMatch))throw new IllegalStateException("Link or share this match first");
    }
    private static void validate(MatchSnapshot match,String action){
        Objects.requireNonNull(match);
        if(action==null||action.trim().isEmpty())throw new IllegalArgumentException("Vendor action required");
    }
}
