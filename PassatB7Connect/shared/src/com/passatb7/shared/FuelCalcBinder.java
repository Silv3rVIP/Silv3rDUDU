package com.passatb7.shared;

import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.View;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.TextView;
import java.util.Locale;

/**
 * Bidirectional 3-way fuel receipt calculator binding Liters, Price/L, and Total Cost
 * plus live L/100km consumption preview across Headunit and Phone Companion forms.
 */
public final class FuelCalcBinder {

    public enum Field { LITERS, PRICE, TOTAL }

    private final EditText etLit;
    private final EditText etPpl;
    private final EditText etTot;
    private final EditText etOdo;
    private final CheckBox cbFull;
    private final TextView tvPreview;
    private final int normalTextColor;
    private final int autoTextColor;

    private String currencySymbol;
    private double prevFullOdoKm;
    private boolean updating = false;
    private Field lastManual = null;
    private Field prevManual = null;
    private Field autoField = null;

    public FuelCalcBinder(EditText etLit, EditText etPpl, EditText etTot,
                          EditText etOdo, CheckBox cbFull, TextView tvPreview,
                          String currencySymbol, double prevFullOdoKm,
                          int normalTextColor, int autoTextColor) {
        this.etLit = etLit;
        this.etPpl = etPpl;
        this.etTot = etTot;
        this.etOdo = etOdo;
        this.cbFull = cbFull;
        this.tvPreview = tvPreview;
        this.currencySymbol = TextUtils.isEmpty(currencySymbol) ? "KM" : currencySymbol;
        this.prevFullOdoKm = Math.max(0.0, prevFullOdoKm);
        this.normalTextColor = normalTextColor != 0 ? normalTextColor
                : (etLit != null ? etLit.getCurrentTextColor() : 0xFFF8FAFC);
        this.autoTextColor = autoTextColor != 0 ? autoTextColor : 0xFF10B981;

        seedInitialState();
        attachWatchers();
        updatePreview();
    }

    public static FuelCalcBinder attach(EditText etLit, EditText etPpl, EditText etTot,
                                        EditText etOdo, CheckBox cbFull, TextView tvPreview,
                                        String currencySymbol, double prevFullOdoKm,
                                        int normalTextColor, int autoTextColor) {
        return new FuelCalcBinder(etLit, etPpl, etTot, etOdo, cbFull, tvPreview,
                currencySymbol, prevFullOdoKm, normalTextColor, autoTextColor);
    }

    public void updateContext(double prevFullOdoKm, String currencySymbol) {
        if (prevFullOdoKm > 0.0) this.prevFullOdoKm = prevFullOdoKm;
        if (!TextUtils.isEmpty(currencySymbol)) this.currencySymbol = currencySymbol;
        updatePreview();
    }

    public void resetManualState(double defaultPrice) {
        updating = true;
        try {
            if (etLit != null) {
                etLit.setText("");
                etLit.setTextColor(normalTextColor);
            }
            if (etTot != null) {
                etTot.setText("");
                etTot.setTextColor(normalTextColor);
            }
            if (etPpl != null) {
                if (defaultPrice > 0.0) etPpl.setText(formatPrice(defaultPrice));
                etPpl.setTextColor(normalTextColor);
            }
            autoField = null;
            lastManual = defaultPrice > 0.0 ? Field.PRICE : null;
            prevManual = null;
        } finally {
            updating = false;
        }
        updatePreview();
    }

    public static double parseDecimal(String s, double def) {
        if (s == null) return def;
        String clean = s.trim().replace(',', '.');
        if (clean.isEmpty()) return def;
        try {
            double v = Double.parseDouble(clean);
            return (Double.isNaN(v) || Double.isInfinite(v)) ? def : v;
        } catch (Throwable ignored) {
            return def;
        }
    }

    /**
     * Resolves missing third field from any two positive inputs among [liters, pricePerL, totalCost].
     */
    public static double[] resolveRefuelTriple(double lit, double ppl, double tot) {
        double l = Math.max(0.0, lit);
        double p = Math.max(0.0, ppl);
        double t = Math.max(0.0, tot);
        if (l <= 0.0 && t > 0.0 && p > 0.0) {
            l = t / p;
        } else if (t <= 0.0 && l > 0.0 && p > 0.0) {
            t = l * p;
        } else if (p <= 0.0 && l > 0.0 && t > 0.0) {
            p = t / l;
        }
        return new double[]{l, p, t};
    }

    private void seedInitialState() {
        double l = valOf(etLit);
        double p = valOf(etPpl);
        double t = valOf(etTot);
        if (l > 0.0 && p > 0.0 && t <= 0.0) {
            updating = true;
            try {
                setFieldText(etTot, String.format(Locale.US, "%.2f", l * p), autoTextColor);
                autoField = Field.TOTAL;
                lastManual = Field.LITERS;
                prevManual = Field.PRICE;
            } finally {
                updating = false;
            }
        } else if (t > 0.0 && p > 0.0 && l <= 0.0) {
            updating = true;
            try {
                setFieldText(etLit, String.format(Locale.US, "%.2f", t / p), autoTextColor);
                autoField = Field.LITERS;
                lastManual = Field.TOTAL;
                prevManual = Field.PRICE;
            } finally {
                updating = false;
            }
        } else if (l > 0.0 && t > 0.0 && p <= 0.0) {
            updating = true;
            try {
                setFieldText(etPpl, formatPrice(t / l), autoTextColor);
                autoField = Field.PRICE;
                lastManual = Field.LITERS;
                prevManual = Field.TOTAL;
            } finally {
                updating = false;
            }
        } else if (p > 0.0 && l > 0.0) {
            lastManual = Field.LITERS;
            prevManual = Field.PRICE;
        } else if (p > 0.0) {
            lastManual = Field.PRICE;
        } else if (l > 0.0) {
            lastManual = Field.LITERS;
        } else if (t > 0.0) {
            lastManual = Field.TOTAL;
        }
    }

    private void attachWatchers() {
        watchNumeric(etLit, Field.LITERS);
        watchNumeric(etPpl, Field.PRICE);
        watchNumeric(etTot, Field.TOTAL);
        if (etOdo != null) {
            etOdo.addTextChangedListener(new SimpleWatcher() {
                @Override public void onAfter(Editable s) {
                    if (!updating) updatePreview();
                }
            });
        }
        if (cbFull != null) {
            cbFull.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                    if (!updating) updatePreview();
                }
            });
        }
    }

    private void watchNumeric(final EditText et, final Field f) {
        if (et == null) return;
        et.addTextChangedListener(new SimpleWatcher() {
            @Override public void onAfter(Editable s) {
                if (!updating) onUserEdited(f);
            }
        });
    }

    private void onUserEdited(Field f) {
        EditText editedEt = fieldView(f);
        if (editedEt != null) editedEt.setTextColor(normalTextColor);
        if (autoField == f) autoField = null;

        if (lastManual != f) {
            prevManual = lastManual;
            lastManual = f;
        }
        // If user cleared the edited field, clear auto-derived target so stale values don't linger
        if (valOf(editedEt) <= 0.0) {
            if (autoField != null) {
                updating = true;
                try {
                    setFieldText(fieldView(autoField), "", normalTextColor);
                    autoField = null;
                } finally {
                    updating = false;
                }
            }
            updatePreview();
            return;
        }

        Field partner = prevManual;
        if (partner == null || partner == f || valOf(fieldView(partner)) <= 0.0) {
            partner = findOtherPopulated(f);
        }

        if (partner != null) {
            Field target = remainingField(f, partner);
            computeTarget(target);
        }
        updatePreview();
    }

    private Field findOtherPopulated(Field f) {
        if (f != Field.PRICE && valOf(etPpl) > 0.0 && autoField != Field.PRICE) return Field.PRICE;
        if (f != Field.LITERS && valOf(etLit) > 0.0 && autoField != Field.LITERS) return Field.LITERS;
        if (f != Field.TOTAL && valOf(etTot) > 0.0 && autoField != Field.TOTAL) return Field.TOTAL;
        return null;
    }

    private static Field remainingField(Field a, Field b) {
        for (Field c : Field.values()) {
            if (c != a && c != b) return c;
        }
        return Field.TOTAL;
    }

    private void computeTarget(Field target) {
        double l = valOf(etLit);
        double p = valOf(etPpl);
        double t = valOf(etTot);
        String out = null;
        if (target == Field.LITERS && t > 0.0 && p > 0.0) {
            out = String.format(Locale.US, "%.2f", t / p);
        } else if (target == Field.TOTAL && l > 0.0 && p > 0.0) {
            out = String.format(Locale.US, "%.2f", l * p);
        } else if (target == Field.PRICE && t > 0.0 && l > 0.0) {
            out = formatPrice(t / l);
        }
        if (out == null) return;

        updating = true;
        try {
            EditText targetEt = fieldView(target);
            if (targetEt != null) {
                setFieldText(targetEt, out, autoTextColor);
                autoField = target;
            }
        } finally {
            updating = false;
        }
    }

    private void updatePreview() {
        if (tvPreview == null) return;
        double[] tr = resolveRefuelTriple(valOf(etLit), valOf(etPpl), valOf(etTot));
        double l = tr[0], p = tr[1], t = tr[2];
        if (l <= 0.0 && t <= 0.0) {
            tvPreview.setText("Enter any 2 of: Liters, Price/L, Total — 3rd calculates live");
            tvPreview.setTextColor(0xFF94A3B8);
            return;
        }

        StringBuilder sb = new StringBuilder();
        if (l > 0.0 && p > 0.0 && t > 0.0) {
            sb.append(String.format(Locale.US, "%.2f L × %s %s = %.2f %s",
                    l, formatPrice(p), currencySymbol, t, currencySymbol));
            if (autoField != null) {
                sb.append(" (Auto ").append(autoLabel(autoField)).append(")");
            }
        } else if (l > 0.0) {
            sb.append(String.format(Locale.US, "%.2f L", l));
        } else {
            sb.append(String.format(Locale.US, "Total %.2f %s", t, currencySymbol));
        }

        double odo = valOf(etOdo);
        boolean full = cbFull == null || cbFull.isChecked();
        if (full && prevFullOdoKm > 0.0 && odo > prevFullOdoKm + 10.0 && l > 0.5) {
            double deltaKm = odo - prevFullOdoKm;
            double l100 = (l / deltaKm) * 100.0;
            if (l100 > 1.0 && l100 < 50.0) {
                sb.append(String.format(Locale.US, " · %.2f L/100 (+%.0f km)", l100, deltaKm));
            }
        }
        tvPreview.setText(sb.toString());
        tvPreview.setVisibility(View.VISIBLE);
        tvPreview.setTextColor(autoTextColor);
    }

    private static String autoLabel(Field f) {
        if (f == Field.LITERS) return "Liters";
        if (f == Field.PRICE) return "Price/L";
        return "Total";
    }

    private static String formatPrice(double p) {
        long mills = Math.round(p * 1000.0);
        if (mills % 10 != 0) {
            return String.format(Locale.US, "%.3f", mills / 1000.0);
        }
        return String.format(Locale.US, "%.2f", mills / 1000.0);
    }

    private EditText fieldView(Field f) {
        if (f == Field.LITERS) return etLit;
        if (f == Field.PRICE) return etPpl;
        if (f == Field.TOTAL) return etTot;
        return null;
    }

    private static double valOf(EditText et) {
        return et == null ? 0.0 : Math.max(0.0, parseDecimal(et.getText().toString(), 0.0));
    }

    private static void setFieldText(EditText et, String txt, int color) {
        if (et == null) return;
        et.setText(txt);
        et.setTextColor(color);
        if (et.hasFocus()) {
            try { et.setSelection(txt.length()); } catch (Throwable ignored) {}
        }
    }

    private static abstract class SimpleWatcher implements TextWatcher {
        @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
        @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
        @Override public void afterTextChanged(Editable s) { onAfter(s); }
        abstract void onAfter(Editable s);
    }
}
