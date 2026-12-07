
package com.multiagentapp;

import java.io.Serializable;

public class AdvisorRequest implements Serializable {
    private static final long serialVersionUID = 1L;

    private String typNadwozia;
    private String typSilnika;
    private double maksymalnaCena;
    private int minimalnyRok;

    public AdvisorRequest(String typNadwozia, String typSilnika,
                          double maksymalnaCena, int minimalnyRok) {
        this.typNadwozia = typNadwozia;
        this.typSilnika = typSilnika;
        this.maksymalnaCena = maksymalnaCena;
        this.minimalnyRok = minimalnyRok;
    }

    public String getTypNadwozia() {
        return typNadwozia;
    }

    public String getTypSilnika() {
        return typSilnika;
    }

    public double getMaksymalnaCena() {
        return maksymalnaCena;
    }

    public int getMinimalnyRok() {
        return minimalnyRok;
    }
}
