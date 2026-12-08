package com.clogman;

import com.clogman.ClogmanPlugin.RestrictionData;

/**
 * Which restriction data is in use, and which is waiting to replace it. Other data is only taken
 * into use while logged out, so nothing a player relies on in the middle of a fight becomes locked.
 * Safe to use from any thread.
 */
class DataSwitch
{
    private RestrictionData inUse;
    private RestrictionData pending;
    private Integer updatedRevision;

    DataSwitch(RestrictionData inUse)
    {
        this.inUse = inUse;
    }

    synchronized RestrictionData inUse()
    {
        return inUse;
    }

    /**
     * Downloaded data, used if it is newer than what is in use and what is waiting. Returns whether
     * it was taken.
     */
    synchronized boolean offerNewer(RestrictionData newer)
    {
        if (!DataCheck.isNewer(newer, inUse) || pending != null && !DataCheck.isNewer(newer, pending))
        {
            return false;
        }
        pending = newer;
        return true;
    }

    /**
     * Data to switch to whatever its revision, such as the bundled data when downloads are turned
     * off. Nothing changes if it is what is in use already.
     */
    synchronized void switchTo(RestrictionData data)
    {
        pending = data.revision != inUse.revision ? data : null;
    }

    /**
     * Takes the waiting data into use if logged out. Returns it, or null if nothing changed.
     */
    synchronized RestrictionData apply(boolean loggedOut)
    {
        if (pending == null || !loggedOut)
        {
            return null;
        }
        updatedRevision = DataCheck.isNewer(pending, inUse) ? pending.revision : null;
        inUse = pending;
        pending = null;
        return inUse;
    }

    /**
     * The revision of newer data taken into use since this was last asked, to tell the player.
     */
    synchronized Integer takeUpdatedRevision()
    {
        Integer revision = updatedRevision;
        updatedRevision = null;
        return revision;
    }
}
