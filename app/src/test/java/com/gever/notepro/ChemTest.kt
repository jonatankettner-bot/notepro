package com.gever.notepro

import org.junit.Assert.assertEquals
import org.junit.Test

class ChemTest {
    private fun ce(s: String) = Chem.convert(s)

    @Test fun simple() {
        assertEquals("\\mathrm{H_{2}O}", ce("H2O"))
        assertEquals("\\mathrm{Na^{+}}", ce("Na+"))
        assertEquals("\\mathrm{Cl^{-}}", ce("Cl-"))
        assertEquals("\\mathrm{NH_{4}^{+}}", ce("NH4+"))
        assertEquals("\\mathrm{SO_{4}^{2-}}", ce("SO4^2-"))
        assertEquals("\\mathrm{CrO_{4}^{2-}}", ce("CrO4^{2-}"))
        assertEquals("\\mathrm{e^{-}}", ce("e-"))
    }

    @Test fun complexIon() {   // the one Notability drew wrong
        assertEquals("\\mathrm{[Co(NH_{3})_{6}]^{3+}}", ce("[Co(NH3)6]^3+"))
    }

    @Test fun reaction() {
        assertEquals("2\\,\\mathrm{H_{2}} + \\mathrm{O_{2}} \\rightarrow 2\\,\\mathrm{H_{2}O}", ce("2H2 + O2 -> 2H2O"))
        assertEquals("\\mathrm{N_{2}} + 3\\,\\mathrm{H_{2}} \\rightleftharpoons 2\\,\\mathrm{NH_{3}}", ce("N2 + 3H2 <=> 2NH3"))
        assertEquals("\\mathrm{NaCl(s)}", ce("NaCl(s)"))
        assertEquals("\\mathrm{NaCl} \\,\\mathrm{(aq)}", ce("NaCl (aq)"))
        assertEquals("\\mathrm{CuSO_{4}\\cdot 5H_{2}O}", ce("CuSO4*5H2O"))
        assertEquals("\\mathrm{CaCO_{3}} \\stackrel{\\mathrm{Δ}}{\\longrightarrow} \\mathrm{CaO} + \\mathrm{CO_{2}}", ce("CaCO3 ->[Δ] CaO + CO2"))
    }

    @Test fun expandKeepsTheRest() {
        assertEquals("K = \\frac{1}{2} {\\mathrm{H_{2}O}}", Chem.expand("K = \\frac{1}{2} \\ce{H2O}"))
    }
}
