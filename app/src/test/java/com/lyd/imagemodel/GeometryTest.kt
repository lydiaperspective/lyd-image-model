package com.lyd.imagemodel

import org.junit.Assert.*
import org.junit.Test

class GeometryTest {
    @Test fun scaleAndExportsUseMillimetres() {
        val calibration=Calibration(Pt(20.0,10.0),Pt(220.0,10.0),100.0)
        assertTrue(calibration.valid)
        assertEquals(.5,calibration.mmPerPixel,1e-9)
        val m=makeModel(listOf(listOf(Pt(30.0,20.0),Pt(110.0,20.0),Pt(110.0,60.0),Pt(30.0,60.0))),calibration)
        assertEquals(40.0,m.width,1e-9)
        assertEquals(20.0,m.height,1e-9)
        assertTrue(m.svg().contains("width=\"40mm\" height=\"20mm\""))
        assertTrue(m.svg().contains("fill-rule=\"evenodd\""))
        assertTrue(m.dxf().contains("\$INSUNITS\n70\n4"))
        assertTrue(m.dxf().contains("LWPOLYLINE"))
        assertEquals(0.0,m.normalized().bounds.left,1e-9)
    }
    @Test fun invalidCalibrationIsRejected() {
        assertFalse(Calibration(Pt(0.0,0.0),Pt(0.0,0.0),100.0).valid)
        assertFalse(Calibration(Pt(0.0,0.0),Pt(10.0,0.0),-10.0).valid)
        assertFalse(Calibration(Pt(0.0,0.0),Pt(10.0,0.0),Double.NaN).valid)
    }
    @Test fun traceKeepsHoleAndExcludesSeparateRuler() {
        val w=20; val h=16
        val pixels=IntArray(w*h) { -1 }
        fun black(x:Int,y:Int) { pixels[y*w+x]=0xff000000.toInt() }
        for(y in 2..12) for(x in 2..11) if(x !in 5..8 || y !in 5..9) black(x,y)
        for(y in 1..14) for(x in 15..17) black(x,y)
        val loops=traceComponent(pixels,w,h,Pt(3.5,3.5),200)
        assertEquals(2,loops.size)
        assertEquals(110.0,area(loops[0]),1e-9)
        assertEquals(-20.0,area(loops[1]),1e-9)
        assertEquals(10.0,bounds(loops.flatten()).width,1e-9)
    }
    @Test fun quadRejectsBowTie() {
        val quad=listOf(Pt(0.0,0.0),Pt(100.0,10.0),Pt(110.0,70.0),Pt(3.0,60.0))
        assertTrue(validQuad(quad))
        assertFalse(validQuad(listOf(quad[0],quad[2],quad[1],quad[3])))
    }
    @Test fun simplificationRetainsClosedArea() {
        val loop=listOf(Pt(0.0,0.0),Pt(10.0,0.0),Pt(20.0,0.0),Pt(20.0,10.0),Pt(0.0,10.0))
        val simple=simplifyLoop(loop,0.5)
        assertEquals(4,simple.size)
        assertEquals(200.0,area(simple),1e-9)
    }
    @Test fun calibrationFineAdjustment() {
        val c=Calibration(Pt(0.0,0.0),Pt(100.0,0.0),50.0,1.02)
        assertEquals(.51,c.mmPerPixel,1e-9)
    }
}
