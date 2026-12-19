package com.hippo.glgallery;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.hippo.glview.view.GLView;

import org.junit.Test;

import java.util.BitSet;

public class PagerLayoutManagerTest {

    @Test
    public void testSecondaryErrorRemainsVisibleWhenPrimaryIsLoaded() {
        PagerLayoutManager.PairLayoutState state = PagerLayoutManager.resolvePairLayoutState(
                true, false,
                false, true,
                true, false,
                true);
        assertEquals(GLView.VISIBLE, state.primaryVisibility);
        assertEquals("Secondary page error must remain visible for user/retry",
                GLView.VISIBLE, state.secondaryVisibility);
        assertEquals(2, state.primaryPagePosition);
        assertEquals(1, state.secondaryPagePosition);
        assertTrue(state.bringSecondaryToFront);
    }

    @Test
    public void testPrimaryErrorRemainsVisibleWhenSecondaryIsLoaded() {
        PagerLayoutManager.PairLayoutState state = PagerLayoutManager.resolvePairLayoutState(
                false, true,
                true, false,
                true, false,
                true);
        assertEquals(GLView.VISIBLE, state.secondaryVisibility);
        assertEquals("Primary page error must remain visible for user/retry",
                GLView.VISIBLE, state.primaryVisibility);
        assertEquals(2, state.primaryPagePosition);
        assertEquals(1, state.secondaryPagePosition);
        assertTrue(state.bringPrimaryToFront);
        assertFalse("Loaded secondary must not cover the primary retry text",
                state.bringSecondaryToFront);
    }

    @Test
    public void testPrimaryErrorStaysAboveSecondaryImageInLeftToRightMode() {
        PagerLayoutManager.PairLayoutState state = PagerLayoutManager.resolvePairLayoutState(
                false, true,
                true, false,
                true, false,
                false);
        assertEquals(GLView.VISIBLE, state.primaryVisibility);
        assertEquals(GLView.VISIBLE, state.secondaryVisibility);
        assertEquals(1, state.primaryPagePosition);
        assertEquals(2, state.secondaryPagePosition);
        assertTrue(state.bringPrimaryToFront);
        assertFalse("Loaded secondary must not cover the primary retry text",
                state.bringSecondaryToFront);
    }

    @Test
    public void testPrimaryLoadingIndicatorStaysVisibleAndInFrontWhileSecondaryIsLoaded() {
        PagerLayoutManager.PairLayoutState state = PagerLayoutManager.resolvePairLayoutState(
                false, false,
                true, false,
                true, false,
                true);
        assertEquals(GLView.VISIBLE, state.primaryVisibility);
        assertEquals(GLView.VISIBLE, state.secondaryVisibility);
        assertEquals(2, state.primaryPagePosition);
        assertEquals(1, state.secondaryPagePosition);
        assertTrue(state.bringPrimaryToFront);
        assertFalse(state.bringSecondaryToFront);
    }

    @Test
    public void testLoadedNonSpreadSecondaryRemainsVisible() {
        PagerLayoutManager.PairLayoutState state = PagerLayoutManager.resolvePairLayoutState(
                true, false,
                true, false,
                true, false,
                false);
        assertEquals(GLView.VISIBLE, state.primaryVisibility);
        assertEquals(GLView.VISIBLE, state.secondaryVisibility);
    }

    @Test
    public void testRuntimeDetectedSpreadSplitsPairEvenWithoutPreviewMetadata() {
        BitSet previewSpreads = new BitSet();
        BitSet detectedSpreads = new BitSet();

        // Initially paired (0, 1)
        assertEquals(2, PagerLayoutManager.computePairSize(true, false, previewSpreads, detectedSpreads, 6, 0));
        assertEquals(0, PagerLayoutManager.computePairStart(true, false, previewSpreads, detectedSpreads, 1));

        // Page 1 loads with width > height -> runtime spread detected
        detectedSpreads.set(1);

        assertTrue(PagerLayoutManager.isSpreadIndex(previewSpreads, detectedSpreads, 1));
        assertEquals(1, PagerLayoutManager.computePairSize(true, false, previewSpreads, detectedSpreads, 6, 0));
        assertEquals(1, PagerLayoutManager.computePairStart(true, false, previewSpreads, detectedSpreads, 1));
        assertEquals(1, PagerLayoutManager.computePairSize(true, false, previewSpreads, detectedSpreads, 6, 1));
        assertEquals(2, PagerLayoutManager.computePairStart(true, false, previewSpreads, detectedSpreads, 2));
    }
}
