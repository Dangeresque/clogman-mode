package com.clogman;

import com.clogman.ClogmanPlugin.RestrictionData;
import net.runelite.api.GameState;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

public class DataSwitchTest
{
    private final RestrictionData bundled = DataCheckTest.data(0);
    private final RestrictionData kept = DataCheckTest.data(3);
    private final DataSwitch data = new DataSwitch(bundled);

    @Test
    public void newerDataArrivingInTheGameWaitsForLogout()
    {
        assertTrue(data.offerNewer(kept));
        assertNull(data.apply(false));
        assertSame(bundled, data.inUse());
        assertNull(data.takeUpdatedRevision());

        assertSame(kept, data.apply(true));
        assertSame(kept, data.inUse());
        // Applied once only
        assertNull(data.apply(true));
    }

    @Test
    public void newerDataIsUsedAtOnceWhenLoggedOut()
    {
        assertTrue(data.offerNewer(kept));
        assertSame(kept, data.apply(true));
    }

    @Test
    public void playerIsToldOnceAboutNewerData()
    {
        data.offerNewer(kept);
        data.apply(true);
        assertEquals((Integer) 3, data.takeUpdatedRevision());
        assertNull(data.takeUpdatedRevision());
    }

    @Test
    public void dataThatIsNotNewerIsNotTaken()
    {
        assertFalse(data.offerNewer(DataCheckTest.data(0)));
        data.offerNewer(kept);
        // Not newer than what is waiting either
        assertFalse(data.offerNewer(DataCheckTest.data(2)));
        assertFalse(data.offerNewer(DataCheckTest.data(3)));
        RestrictionData newest = DataCheckTest.data(4);
        assertTrue(data.offerNewer(newest));
        assertSame(newest, data.apply(true));
    }

    @Test
    public void turningDownloadsOffGoesBackToTheBundledDataOnLogout()
    {
        DataSwitch data = new DataSwitch(kept);
        data.switchTo(bundled);
        assertNull(data.apply(false));
        assertSame(kept, data.inUse());
        assertSame(bundled, data.apply(true));
        // Older data is not news
        assertNull(data.takeUpdatedRevision());
    }

    @Test
    public void turningDownloadsOnAgainGoesBackToTheKeptData()
    {
        data.switchTo(kept);
        assertSame(kept, data.apply(true));
        assertEquals((Integer) 3, data.takeUpdatedRevision());
    }

    @Test
    public void switchingToWhatIsInUseCancelsWhatWasWaiting()
    {
        data.offerNewer(kept);
        data.switchTo(DataCheckTest.data(0));
        assertNull(data.apply(true));
        assertSame(bundled, data.inUse());
    }

    @Test
    public void onlyTheLoginScreenAndBeforeCountAsLoggedOut()
    {
        assertTrue(ClogmanPlugin.isLoggedOut(GameState.LOGIN_SCREEN));
        assertTrue(ClogmanPlugin.isLoggedOut(GameState.LOGIN_SCREEN_AUTHENTICATOR));
        assertTrue(ClogmanPlugin.isLoggedOut(GameState.STARTING));
        assertTrue(ClogmanPlugin.isLoggedOut(GameState.UNKNOWN));
        for (GameState state : new GameState[]{GameState.LOGGED_IN, GameState.LOADING, GameState.LOGGING_IN,
            GameState.HOPPING, GameState.CONNECTION_LOST})
        {
            assertFalse(state.toString(), ClogmanPlugin.isLoggedOut(state));
        }
    }
}
