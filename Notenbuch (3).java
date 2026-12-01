import java.awt.*;
import java.awt.event.*;
import java.io.IOException;
import java.nio.channels.OverlappingFileLockException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.List;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableModel;

public class Notenbuch extends JFrame {
    private static final String[] FAECHER = {
        "Mathematik", "Physik", "Chemie", "Biologie", "Informatik",
        "Politik und Gesellschaft", "Wirtschaft und Recht", "Deutsch",
        "Englisch", "Französisch", "Musik", "Ethik", "Sport"
    };

    enum Art {
        MUENDLICH("Mündlich", "M"),
        TEST_SCHRIFTLICH("Test angekündigt", "TA"),
        TEST_UNANGEKUENDIGT("Test unangekündigt", "EX"),
        ABFRAGE_MUENDLICH("Abfrage mündlich", "AM"),
        ABFRAGE_SCHRIFTLICH("Abfrage schriftlich", "AS"),
        SCHULAUFGABE("Schulaufgabe", "SA");

        final String text;
        final String kuerzel;

        Art(String text, String kuerzel) {
            this.text = text;
            this.kuerzel = kuerzel;
        }

        @Override public String toString() { return text; }
    }

    private static final DateTimeFormatter DATUM = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final Color HOVER = Color.decode("#315e1f");

    record Note(String fach, Art art, int wert, LocalDate datum, Integer punkte, Integer maximum) {
        Note {
            if (fach == null || fach.isBlank() || art == null || wert < 1 || wert > 6) {
                throw new IllegalArgumentException("Ungültiger Noteneintrag");
            }
            if ((punkte == null) != (maximum == null) ||
                    (punkte != null && (punkte < 0 || maximum <= 0 || punkte > maximum))) {
                throw new IllegalArgumentException("Ungültige Punkteangabe");
            }
        }
    }

    private final Path datei;
    private final FileChannel sperre;
    private final List<Note> noten = new ArrayList<>();
    private final Map<String, Boolean> erlaubteSchulaufgaben = new LinkedHashMap<>();
    private final Map<String, Integer> anzahlSchulaufgaben = new LinkedHashMap<>();
    private final Map<String, JCheckBox> fachHaekchen = new LinkedHashMap<>();
    private final Map<String, JComboBox<String>> fachGewichtung = new LinkedHashMap<>();
    private final JTextField name = new JTextField("Mein Name", 16);
    private final JTextField note = new JTextField("Note", 4);
    private final JTextField punkte = new JTextField(4);
    private final JTextField maximum = new JTextField(4);
    private final JButton datumKnopf = new JButton();
    private LocalDate eingabeDatum = LocalDate.now();
    private final JComboBox<String> fach = new JComboBox<>(FAECHER);
    private final JComboBox<Art> art = new JComboBox<>();
    private final JLabel gesamtText = new JLabel("Ø –", SwingConstants.CENTER);
    private final JLabel ampel = new JLabel("Keine Noten", SwingConstants.CENTER);
    private final JLabel status = new JLabel(" ");
    private final NumberFormat format = NumberFormat.getNumberInstance(Locale.GERMANY);
    private final DefaultTableModel modell = new DefaultTableModel(
            new String[] {"Fach / Note", "Ø Schulaufgaben", "Ø weitere", "Ø Fach"}, 0) {
        @Override public boolean isCellEditable(int row, int column) { return false; }
    };
    private final List<Note> zeilenNoten = new ArrayList<>();
    private final List<String> zeilenFaecher = new ArrayList<>();

    private String aktuellesFach = FAECHER[0];
    private Art letzteArt = Art.MUENDLICH;
    private boolean aendereArt = false;

    public Notenbuch(Path datei, FileChannel sperre) throws IOException {
        super("Notenbuch – Zeugnisübersicht");
        this.datei = datei;
        this.sperre = sperre;
        format.setMinimumFractionDigits(2);
        format.setMaximumFractionDigits(2);

        for (String titel : FAECHER) {
            erlaubteSchulaufgaben.put(titel, false);
            anzahlSchulaufgaben.put(titel, 3);
        }
        laden();
        fach.setEditable(false);
        fach.setSelectedItem(aktuellesFach);
        artAktualisieren(letzteArt);

        JPanel inhalt = new JPanel(new BorderLayout(12, 12));
        inhalt.setBorder(BorderFactory.createEmptyBorder(14, 14, 14, 14));

        JPanel kopf = new JPanel(new BorderLayout(12, 0));
        kopf.add(kachel("Name", name), BorderLayout.WEST);
        gesamtText.setFont(gesamtText.getFont().deriveFont(Font.BOLD, 24f));
        kopf.add(kachel("Gesamtdurchschnitt (alle benoteten Fächer)", gesamtText), BorderLayout.CENTER);
        ampel.setOpaque(true);
        ampel.setPreferredSize(new Dimension(145, 56));
        kopf.add(kachel("Einstufung", ampel), BorderLayout.EAST);
        inhalt.add(kopf, BorderLayout.NORTH);

        JTable tabelle = new JTable(modell);
        tabelle.setFillsViewportHeight(true);
        tabelle.getTableHeader().setReorderingAllowed(false);
        tabelle.getColumnModel().getColumn(0).setPreferredWidth(380);
        for (int i = 1; i < 4; i++) tabelle.getColumnModel().getColumn(i).setPreferredWidth(120);
        tabelle.setRowHeight(30);
        tabelle.setDefaultRenderer(Object.class, new javax.swing.table.DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable table, Object value,
                    boolean selected, boolean focus, int row, int column) {
                super.getTableCellRendererComponent(table, value, selected, focus, row, column);
                int modellZeile = table.convertRowIndexToModel(row);
                Note eintrag = modellZeile < zeilenNoten.size() ? zeilenNoten.get(modellZeile) : null;
                if (eintrag != null && column == 0) {
                    setText("<html>&nbsp;&nbsp;&nbsp;&nbsp;<b>" + eintrag.wert()
                            + "</b><sup>" + eintrag.art().kuerzel + "</sup></html>");
                }
                if (eintrag != null && Integer.valueOf(row).equals(table.getClientProperty("hoverRow"))) {
                    setBackground(HOVER);
                    setForeground(Color.WHITE);
                } else if (eintrag != null && column == 0) {
                    switch (eintrag.wert()) {
                        case 1, 2 -> { setBackground(new Color(48, 146, 75)); setForeground(Color.WHITE); }
                        case 3, 4 -> { setBackground(new Color(248, 206, 73)); setForeground(Color.BLACK); }
                        case 5 -> { setBackground(new Color(205, 64, 56)); setForeground(Color.WHITE); }
                        default -> { setBackground(new Color(112, 24, 33)); setForeground(Color.WHITE); }
                    }
                } else if (!selected) {
                    setBackground(table.getBackground());
                    setForeground(table.getForeground());
                }
                return this;
            }
        });
        tabelle.putClientProperty("hoverRow", -1);
        javax.swing.Timer einzelKlick = new javax.swing.Timer(250, e -> {
            Note getroffen = (Note) tabelle.getClientProperty("clickedNote");
            if (getroffen != null) detailsAnzeigen(getroffen);
        });
        einzelKlick.setRepeats(false);
        tabelle.addMouseMotionListener(new MouseMotionAdapter() {
            @Override public void mouseMoved(MouseEvent e) {
                int row = tabelle.rowAtPoint(e.getPoint());
                if (row < 0 || tabelle.convertRowIndexToModel(row) >= zeilenNoten.size()
                        || zeilenNoten.get(tabelle.convertRowIndexToModel(row)) == null) row = -1;
                if (!Integer.valueOf(row).equals(tabelle.getClientProperty("hoverRow"))) {
                    tabelle.putClientProperty("hoverRow", row);
                    tabelle.repaint();
                }
                tabelle.setCursor(Cursor.getPredefinedCursor(row < 0 ? Cursor.DEFAULT_CURSOR : Cursor.HAND_CURSOR));
            }
        });
        tabelle.addMouseListener(new MouseAdapter() {
            private void kontextmenue(MouseEvent e) {
                if (!e.isPopupTrigger()) return;
                einzelKlick.stop();
                int row = tabelle.rowAtPoint(e.getPoint());
                if (row < 0) return;
                int index = tabelle.convertRowIndexToModel(row);
                if (index >= zeilenNoten.size()) return;
                Note eintrag = zeilenNoten.get(index);
                if (eintrag == null) return;
                tabelle.setRowSelectionInterval(row, row);
                JPopupMenu menue = new JPopupMenu();
                JMenuItem loeschen = new JMenuItem("Löschen");
                loeschen.setForeground(new Color(180, 35, 35));
                loeschen.addActionListener(aktion -> noteLoeschen(eintrag));
                menue.add(loeschen);
                menue.show(tabelle, e.getX(), e.getY());
            }
            @Override public void mousePressed(MouseEvent e) { kontextmenue(e); }
            @Override public void mouseReleased(MouseEvent e) { kontextmenue(e); }
            @Override public void mouseExited(MouseEvent e) {
                tabelle.putClientProperty("hoverRow", -1);
                tabelle.repaint();
            }
            @Override public void mouseClicked(MouseEvent e) {
                if (!SwingUtilities.isLeftMouseButton(e)) return;
                int row = tabelle.rowAtPoint(e.getPoint());
                if (row < 0) return;
                int index = tabelle.convertRowIndexToModel(row);
                if (e.getClickCount() >= 2) {
                    einzelKlick.stop();
                    verlaufAnzeigen(zeilenFaecher.get(index));
                } else if (e.getClickCount() == 1 && zeilenNoten.get(index) != null) {
                    tabelle.putClientProperty("clickedNote", zeilenNoten.get(index));
                    einzelKlick.restart();
                }
            }
        });
        inhalt.add(new JScrollPane(tabelle), BorderLayout.CENTER);

        JPanel auswahl = new JPanel();
        auswahl.setLayout(new BoxLayout(auswahl, BoxLayout.Y_AXIS));
        for (String titel : FAECHER) {
            JCheckBox haekchen = new JCheckBox(titel, erlaubteSchulaufgaben.get(titel));
            haekchen.setAlignmentX(Component.LEFT_ALIGNMENT);
            fachHaekchen.put(titel, haekchen);
            JComboBox<String> gewichtung = new JComboBox<>(new String[] {"2 SA (1:1)", "3+ SA (2:1)"});
            gewichtung.setSelectedIndex(anzahlSchulaufgaben.get(titel) == 2 ? 0 : 1);
            gewichtung.setEnabled(haekchen.isSelected());
            fachGewichtung.put(titel, gewichtung);
            JPanel zeile = new JPanel(new BorderLayout());
            zeile.add(haekchen, BorderLayout.CENTER);
            zeile.add(gewichtung, BorderLayout.EAST);
            zeile.setMaximumSize(new Dimension(Integer.MAX_VALUE, 32));
            zeile.setAlignmentX(Component.LEFT_ALIGNMENT);
            auswahl.add(zeile);
        }
        JScrollPane scroll = new JScrollPane(auswahl);
        scroll.setPreferredSize(new Dimension(340, 250));
        inhalt.add(kachel("Schulaufgaben erlaubt für", scroll), BorderLayout.EAST);

        JPanel eingabe = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
        JButton plus = new JButton("+ Note hinzufügen");
        fach.setPreferredSize(new Dimension(180, 28));
        art.setPreferredSize(new Dimension(175, 28));
        note.setPreferredSize(new Dimension(95, 29));
        note.setToolTipText("Note von 1 bis 6");
        note.setForeground(Color.GRAY);
        note.addFocusListener(new FocusAdapter() {
            @Override public void focusGained(FocusEvent e) {
                if ("Note".equals(note.getText())) {
                    note.setText("");
                    note.setForeground(Color.BLACK);
                }
            }
            @Override public void focusLost(FocusEvent e) {
                if (note.getText().isBlank()) {
                    note.setText("Note");
                    note.setForeground(Color.GRAY);
                }
            }
        });
        datumKnopf.setText(DATUM.format(eingabeDatum) + " ▾");
        datumKnopf.addActionListener(e -> kalenderAnzeigen());
        eingabe.add(kachel("Fach", fach));
        eingabe.add(kachel("Note 1–6", note));
        eingabe.add(kachel("Art", art));
        eingabe.add(kachel("Datum", datumKnopf));
        eingabe.add(kachel("Punkte", punkte));
        eingabe.add(kachel("von", maximum));
        eingabe.add(plus);
        JPanel fuss = new JPanel(new BorderLayout());
        fuss.add(eingabe, BorderLayout.CENTER);
        fuss.add(status, BorderLayout.SOUTH);
        inhalt.add(fuss, BorderLayout.SOUTH);
        setContentPane(inhalt);

        javax.swing.Timer timer = new javax.swing.Timer(350, e -> speichern());
        timer.setRepeats(false);
        name.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { timer.restart(); }
            @Override public void removeUpdate(DocumentEvent e) { timer.restart(); }
            @Override public void changedUpdate(DocumentEvent e) { timer.restart(); }
        });

        fach.addActionListener(e -> {
            aktuellesFach = (String) fach.getSelectedItem();
            artAktualisieren((Art) art.getSelectedItem());
            speichern();
        });
        art.addActionListener(e -> {
            if (!aendereArt && art.getSelectedItem() != null) speichern();
        });
        for (Map.Entry<String, JCheckBox> eintrag : fachHaekchen.entrySet()) {
            String titel = eintrag.getKey();
            eintrag.getValue().addActionListener(e -> {
                erlaubteSchulaufgaben.put(titel, eintrag.getValue().isSelected());
                fachGewichtung.get(titel).setEnabled(eintrag.getValue().isSelected());
                if (titel.equals(aktuellesFach)) artAktualisieren((Art) art.getSelectedItem());
                anzeigen();
                speichern();
            });
            fachGewichtung.get(titel).addActionListener(e -> {
                anzahlSchulaufgaben.put(titel, fachGewichtung.get(titel).getSelectedIndex() == 0 ? 2 : 3);
                anzeigen();
                speichern();
            });
        }
        plus.addActionListener(e -> hinzufuegen());
        note.addActionListener(e -> hinzufuegen());

        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) {
                if (speichern()) {
                    timer.stop();
                    try { sperre.close(); } catch (IOException fehler) { fehler.printStackTrace(); }
                    dispose();
                }
            }
        });

        anzeigen();
        setMinimumSize(new Dimension(1100, 560));
        setSize(1320, 700);
        setLocationRelativeTo(null);
    }

    private JPanel kachel(String titel, JComponent komponente) {
        JPanel gruppe = new JPanel(new BorderLayout());
        gruppe.setBorder(BorderFactory.createTitledBorder(titel));
        gruppe.add(komponente, BorderLayout.CENTER);
        return gruppe;
    }

    private void artAktualisieren(Art bevorzugt) {
        aendereArt = true;
        DefaultComboBoxModel<Art> arten = new DefaultComboBoxModel<>();
        for (Art typ : Art.values()) {
            if (typ != Art.SCHULAUFGABE || erlaubteSchulaufgaben.get(aktuellesFach)) {
                arten.addElement(typ);
            }
        }
        art.setModel(arten);
        art.setSelectedItem(bevorzugt == Art.SCHULAUFGABE &&
                !erlaubteSchulaufgaben.get(aktuellesFach) ? Art.MUENDLICH : bevorzugt);
        aendereArt = false;
    }

    private void hinzufuegen() {
        String wert = note.getText().strip();
        if (!wert.matches("[1-6]")) {
            status.setText("Bitte eine ganze Note von 1 bis 6 eingeben.");
            note.requestFocusInWindow();
            note.selectAll();
            return;
        }
        String gewaehlt = (String) fach.getSelectedItem();
        Art typ = (Art) art.getSelectedItem();
        if (typ == Art.SCHULAUFGABE && !erlaubteSchulaufgaben.get(gewaehlt)) {
            status.setText("Für dieses Fach sind Schulaufgaben nicht aktiviert.");
            return;
        }
        Integer erreicht = null, gesamt = null;
        try {
            if (!punkte.getText().isBlank() || !maximum.getText().isBlank()) {
                erreicht = Integer.valueOf(punkte.getText().strip());
                gesamt = Integer.valueOf(maximum.getText().strip());
                if (erreicht < 0 || gesamt <= 0 || erreicht > gesamt)
                    throw new NumberFormatException();
            }
        } catch (NumberFormatException fehler) {
            status.setText("Punkte bitte als ganze Zahlen eingeben: erreicht / maximal.");
            return;
        }
        noten.add(new Note(gewaehlt, typ, Integer.parseInt(wert), eingabeDatum, erreicht, gesamt));
        if (!speichern()) {
            noten.remove(noten.size() - 1);
            anzeigen();
            return;
        }
        anzeigen();
        note.setText("");
        punkte.setText("");
        maximum.setText("");
        note.requestFocusInWindow();
        status.setText("Note " + wert + " in " + gewaehlt + " gespeichert.");
    }

    private double mittel(List<Note> liste) {
        return liste.stream().mapToInt(Note::wert).average().orElse(Double.NaN);
    }

    private String zeige(double zahl) {
        return Double.isNaN(zahl) ? "–" : format.format(zahl);
    }

    private void anzeigen() {
        modell.setRowCount(0);
        zeilenNoten.clear();
        zeilenFaecher.clear();
        double summe = 0;
        int faecherMitNoten = 0;
        int kritischeFaecher = 0;

        for (String titel : FAECHER) {
            List<Note> sa = new ArrayList<>();
            List<Note> weitere = new ArrayList<>();
            for (Note eintrag : noten) {
                if (!titel.equals(eintrag.fach())) continue;
                if (eintrag.art() == Art.SCHULAUFGABE) sa.add(eintrag);
                else weitere.add(eintrag);
            }
            double saMittel = mittel(sa);
            double weitereMittel = mittel(weitere);
            double fachMittel;
            if (!Double.isNaN(saMittel) && !Double.isNaN(weitereMittel)) {
                int anteilSA = anzahlSchulaufgaben.get(titel) == 2 ? 1 : 2;
                fachMittel = (anteilSA * saMittel + weitereMittel) / (anteilSA + 1);
            } else {
                fachMittel = Double.isNaN(saMittel) ? weitereMittel : saMittel;
            }

            zeile(titel, null, titel, zeige(saMittel), zeige(weitereMittel), zeige(fachMittel));
            if (!sa.isEmpty()) {
                zeile(titel, null, "    Schulaufgaben", "", "", "");
                for (Note eintrag : sa) {
                    zeile(titel, eintrag, "        " + eintrag.wert() + " " + eintrag.art().kuerzel, "", "", "");
                }
            }
            if (!weitere.isEmpty()) {
                zeile(titel, null, "    Weitere Noten", "", "", "");
                for (Note eintrag : weitere) {
                    zeile(titel, eintrag, "        " + eintrag.wert() + " " + eintrag.art().kuerzel, "", "", "");
                }
            }

            if (!Double.isNaN(fachMittel)) {
                summe += fachMittel;
                faecherMitNoten++;
                if (fachMittel >= 4.5) kritischeFaecher++;
            }
        }

        if (faecherMitNoten == 0) {
            gesamtText.setText("Ø –");
            faerbeAmpel("Keine Noten", new Color(225, 225, 225), Color.BLACK);
            return;
        }
        double gesamt = summe / faecherMitNoten;
        gesamtText.setText("Ø " + zeige(gesamt));
        if (gesamt >= 5.5 || kritischeFaecher >= 2) {
            faerbeAmpel("Rot", new Color(190, 48, 48), Color.WHITE);
        } else if (gesamt >= 4.5) {
            faerbeAmpel("Gelb", new Color(245, 161, 41), Color.BLACK);
        } else {
            faerbeAmpel("Grün", new Color(60, 155, 80), Color.WHITE);
        }
        ampel.setToolTipText("Rot: mindestens zwei Fachwerte ab 4,5 oder Gesamtdurchschnitt ab 5,5");
    }

    private void zeile(String fachname, Note eintrag, Object... werte) {
        zeilenFaecher.add(fachname);
        zeilenNoten.add(eintrag);
        modell.addRow(werte);
    }

    private void noteLoeschen(Note eintrag) {
        int index = -1;
        for (int i = 0; i < noten.size(); i++) {
            if (noten.get(i) == eintrag) { index = i; break; }
        }
        if (index < 0) return;
        noten.remove(index);
        if (!speichern()) {
            noten.add(index, eintrag);
            anzeigen();
            return;
        }
        anzeigen();
        status.setText("Note " + eintrag.wert() + " in " + eintrag.fach() + " gelöscht.");
    }

    private void detailsAnzeigen(Note eintrag) {
        int gewicht = eintrag.art() == Art.SCHULAUFGABE
                ? (anzahlSchulaufgaben.get(eintrag.fach()) == 2 ? 1 : 2) : 1;
        JPanel details = new JPanel(new GridLayout(0, 2, 12, 10));
        details.add(new JLabel("Fach:"));
        details.add(new JLabel(eintrag.fach()));
        details.add(new JLabel("Note:"));
        details.add(new JLabel(Integer.toString(eintrag.wert())));
        details.add(new JLabel("Testart:"));
        details.add(new JLabel(eintrag.art().toString()));
        details.add(new JLabel("Datum:"));
        details.add(new JLabel(eintrag.datum() == null ? "Nicht erfasst" : DATUM.format(eintrag.datum())));
        details.add(new JLabel("Punkte:"));
        details.add(new JLabel(eintrag.punkte() == null ? "Nicht erfasst"
                : eintrag.punkte() + " / " + eintrag.maximum()));
        details.add(new JLabel("Gruppengewichtung:"));
        details.add(new JLabel("×" + gewicht));
        JOptionPane.showMessageDialog(this, details, "Notendetails", JOptionPane.PLAIN_MESSAGE);
    }

    private void kalenderAnzeigen() {
        JDialog dialog = new JDialog(this, "Datum auswählen", true);
        JPanel kalender = new JPanel(new BorderLayout(8, 8));
        kalender.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        YearMonth[] monat = {YearMonth.from(eingabeDatum)};
        JPanel tage = new JPanel(new GridLayout(0, 7, 4, 4));
        JLabel titel = new JLabel("", SwingConstants.CENTER);
        Runnable zeichnen = () -> {
            titel.setText(monat[0].getMonth().getDisplayName(java.time.format.TextStyle.FULL,
                    Locale.GERMAN) + " " + monat[0].getYear());
            tage.removeAll();
            for (String woche : new String[] {"Mo", "Di", "Mi", "Do", "Fr", "Sa", "So"})
                tage.add(new JLabel(woche, SwingConstants.CENTER));
            int leer = monat[0].atDay(1).getDayOfWeek().getValue() - 1;
            for (int i = 0; i < leer; i++) tage.add(new JLabel());
            for (int tag = 1; tag <= monat[0].lengthOfMonth(); tag++) {
                LocalDate gewaehlt = monat[0].atDay(tag);
                JButton knopf = new JButton(Integer.toString(tag));
                if (gewaehlt.equals(eingabeDatum)) knopf.setFont(knopf.getFont().deriveFont(Font.BOLD));
                knopf.setMargin(new Insets(4, 3, 4, 3));
                knopf.addActionListener(e -> {
                    eingabeDatum = gewaehlt;
                    datumKnopf.setText(DATUM.format(gewaehlt) + " ▾");
                    dialog.dispose();
                });
                tage.add(knopf);
            }
            tage.revalidate();
            tage.repaint();
        };
        JButton zurueck = new JButton("‹");
        JButton vor = new JButton("›");
        zurueck.addActionListener(e -> { monat[0] = monat[0].minusMonths(1); zeichnen.run(); });
        vor.addActionListener(e -> { monat[0] = monat[0].plusMonths(1); zeichnen.run(); });
        JPanel navigation = new JPanel(new BorderLayout());
        navigation.add(zurueck, BorderLayout.WEST);
        navigation.add(titel, BorderLayout.CENTER);
        navigation.add(vor, BorderLayout.EAST);
        kalender.add(navigation, BorderLayout.NORTH);
        kalender.add(tage, BorderLayout.CENTER);
        zeichnen.run();
        dialog.setContentPane(kalender);
        dialog.setSize(390, 320);
        dialog.setLocationRelativeTo(this);
        dialog.setVisible(true);
    }

    private double fachDurchschnitt(String fachname) {
        List<Note> sa = new ArrayList<>(), klein = new ArrayList<>();
        for (Note n : noten) {
            if (!n.fach().equals(fachname)) continue;
            if (n.art() == Art.SCHULAUFGABE) sa.add(n); else klein.add(n);
        }
        double gross = mittel(sa), weitere = mittel(klein);
        if (Double.isNaN(gross)) return weitere;
        if (Double.isNaN(weitere)) return gross;
        int g = anzahlSchulaufgaben.get(fachname) == 2 ? 1 : 2;
        return (g * gross + weitere) / (g + 1);
    }

    private void verlaufAnzeigen(String fachname) {
        List<Note> daten = new ArrayList<>();
        for (Note n : noten) if (n.fach().equals(fachname) && n.datum() != null) daten.add(n);
        daten.sort(Comparator.comparing(Note::datum));
        if (daten.isEmpty()) {
            JOptionPane.showMessageDialog(this, "Für " + fachname + " sind noch keine datierten Noten vorhanden.",
                    "Notenverlauf", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        double durchschnitt = fachDurchschnitt(fachname);
        JPanel diagramm = new JPanel() {
            @Override protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                Graphics2D bild = (Graphics2D) g.create();
                bild.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                int links = 58, rechts = getWidth() - 36, oben = 35, unten = getHeight() - 75;
                bild.setFont(getFont().deriveFont(12f));
                for (int wert = 1; wert <= 6; wert++) {
                    int y = oben + (wert - 1) * (unten - oben) / 5;
                    bild.setColor(new Color(228, 232, 236));
                    bild.drawLine(links, y, rechts, y);
                    bild.setColor(Color.DARK_GRAY);
                    bild.drawString(Integer.toString(wert), 26, y + 4);
                }
                long beginn = daten.get(0).datum().toEpochDay();
                long ende = daten.get(daten.size() - 1).datum().toEpochDay();
                int[] xs = new int[daten.size()];
                int[] ys = new int[daten.size()];
                for (int i = 0; i < daten.size(); i++) {
                    // Gleiche Tage erhalten dieselbe X-Position.
                    xs[i] = ende == beginn ? (links + rechts) / 2
                            : links + (int) ((daten.get(i).datum().toEpochDay() - beginn)
                                    * (rechts - links) / (ende - beginn));
                    ys[i] = oben + (daten.get(i).wert() - 1) * (unten - oben) / 5;
                }
                int avgY = oben + (int) Math.round((durchschnitt - 1) * (unten - oben) / 5);
                bild.setColor(new Color(35, 110, 210));
                bild.setStroke(new BasicStroke(2f));
                bild.drawLine(links, avgY, rechts, avgY);
                bild.drawString("Ø " + zeige(durchschnitt), rechts - 56, avgY - 7);
                for (int i = 0; i < daten.size(); i++) {
                    int wert = daten.get(i).wert();
                    Color farbe = wert < 3 ? new Color(36, 145, 67)
                            : wert > 3 ? new Color(200, 54, 55) : new Color(120, 120, 120);
                    bild.setColor(farbe);
                    bild.setStroke(new BasicStroke(2.5f));
                    if (i > 0) bild.drawLine(xs[i - 1], ys[i - 1], xs[i], ys[i]);
                    bild.fillOval(xs[i] - 5, ys[i] - 5, 10, 10);
                    bild.drawString(Integer.toString(wert), xs[i] + 7, ys[i] - 8);
                    if (i > 0 && wert != daten.get(i - 1).wert())
                        bild.drawString(wert < daten.get(i - 1).wert() ? "↑" : "↓", xs[i] + 7, ys[i] + 15);
                    bild.setColor(Color.DARK_GRAY);
                    String etikett = daten.get(i).datum().format(DateTimeFormatter.ofPattern("dd.MM.yy"));
                    bild.drawString(etikett, xs[i] - 23, unten + 25 + (i % 2) * 16);
                }
                bild.setColor(Color.DARK_GRAY);
                bild.drawString("Datum →", rechts - 75, getHeight() - 13);
                bild.dispose();
            }
        };
        diagramm.setPreferredSize(new Dimension(Math.max(740, daten.size() * 90 + 110), 350));
        JScrollPane diagrammScroll = new JScrollPane(diagramm);
        diagrammScroll.setPreferredSize(new Dimension(820, 375));
        JOptionPane.showMessageDialog(this, diagrammScroll,
                "Notenverlauf · " + fachname + " (grün < 3, rot > 3, blau = Fach-Ø)",
                JOptionPane.PLAIN_MESSAGE);
    }

    private void faerbeAmpel(String text, Color hintergrund, Color schrift) {
        ampel.setText(text);
        ampel.setBackground(hintergrund);
        ampel.setForeground(schrift);
    }

    private void laden() throws IOException {
        if (Files.notExists(datei)) return;
        Properties daten = new Properties();
        try (var eingabe = Files.newInputStream(datei)) { daten.loadFromXML(eingabe); }
        if (!"1".equals(daten.getProperty("version"))) {
            throw new IOException("Unbekanntes Notenformat.");
        }
        name.setText(daten.getProperty("name", "Mein Name"));
        String geladenesFach = fachnameAktualisieren(daten.getProperty("fach", FAECHER[0]));
        if (Arrays.asList(FAECHER).contains(geladenesFach)) aktuellesFach = geladenesFach;
        try {
            letzteArt = Art.valueOf(daten.getProperty("testart", Art.MUENDLICH.name()));
            int anzahl = Integer.parseInt(daten.getProperty("anzahl", "0"));
            if (anzahl < 0 || anzahl > daten.size() / 3) throw new IOException("Ungültige Notendatei.");
            for (int i = 0; i < anzahl; i++) {
                String s = "note." + i + ".";
                String datum = daten.getProperty(s + "datum");
                String pkt = daten.getProperty(s + "punkte");
                String max = daten.getProperty(s + "maximum");
                noten.add(new Note(fachnameAktualisieren(daten.getProperty(s + "fach")),
                        Art.valueOf(daten.getProperty(s + "testart")),
                        Integer.parseInt(daten.getProperty(s + "wert")),
                        datum == null ? null : LocalDate.parse(datum),
                        pkt == null ? null : Integer.valueOf(pkt),
                        max == null ? null : Integer.valueOf(max)));
            }
        } catch (RuntimeException fehler) {
            throw new IOException("Ungültige Notendatei.", fehler);
        }
        for (String titel : FAECHER) {
            String einstellung = daten.getProperty("schulaufgabe." + titel);
            boolean hatBereitsSA = noten.stream().anyMatch(n ->
                    titel.equals(n.fach()) && n.art() == Art.SCHULAUFGABE);
            erlaubteSchulaufgaben.put(titel, einstellung == null
                    ? hatBereitsSA : Boolean.parseBoolean(einstellung));
            String gewicht = daten.getProperty("anzahlSchulaufgaben." + titel, "3");
            anzahlSchulaufgaben.put(titel, "2".equals(gewicht) ? 2 : 3);
        }
    }

    private String fachnameAktualisieren(String titel) {
        return "Politik und Geselschaft".equals(titel) ? "Politik und Gesellschaft" : titel;
    }

    private boolean speichern() {
        Properties daten = new Properties();
        daten.setProperty("version", "1");
        daten.setProperty("name", name.getText());
        daten.setProperty("fach", aktuellesFach);
        daten.setProperty("testart", ((Art) art.getSelectedItem()).name());
        daten.setProperty("anzahl", Integer.toString(noten.size()));
        for (String titel : FAECHER) {
            daten.setProperty("schulaufgabe." + titel,
                    Boolean.toString(erlaubteSchulaufgaben.get(titel)));
            daten.setProperty("anzahlSchulaufgaben." + titel,
                    Integer.toString(anzahlSchulaufgaben.get(titel)));
        }
        for (int i = 0; i < noten.size(); i++) {
            Note eintrag = noten.get(i);
            String s = "note." + i + ".";
            daten.setProperty(s + "fach", eintrag.fach());
            daten.setProperty(s + "testart", eintrag.art().name());
            daten.setProperty(s + "wert", Integer.toString(eintrag.wert()));
            if (eintrag.datum() != null) daten.setProperty(s + "datum", eintrag.datum().toString());
            if (eintrag.punkte() != null) {
                daten.setProperty(s + "punkte", Integer.toString(eintrag.punkte()));
                daten.setProperty(s + "maximum", Integer.toString(eintrag.maximum()));
            }
        }

        try {
            Path temp = Files.createTempFile(datei.getParent(), "noten-", ".tmp");
            try {
                try (var ausgabe = Files.newOutputStream(temp)) {
                    daten.storeToXML(ausgabe, "Notenbuch");
                }
                Files.move(temp, datei, StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } finally {
                Files.deleteIfExists(temp);
            }
            status.setText("Lokal gespeichert.");
            return true;
        } catch (IOException fehler) {
            status.setText("Speichern fehlgeschlagen: " + fehler.getMessage());
            return false;
        }
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            FileChannel dateisperre = null;
            try {
                String lokal = System.getenv("LOCALAPPDATA");
                Path ordner = lokal == null
                        ? Path.of(System.getProperty("user.home"), ".notenbuch")
                        : Path.of(lokal, "Notenbuch");
                Files.createDirectories(ordner);
                dateisperre = FileChannel.open(ordner.resolve("noten.lock"),
                        StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                try {
                    if (dateisperre.tryLock() == null)
                        throw new IOException("Notenbuch ist bereits geöffnet.");
                } catch (OverlappingFileLockException fehler) {
                    throw new IOException("Notenbuch ist bereits in diesem Java-Prozess geöffnet.", fehler);
                }
                new Notenbuch(ordner.resolve("noten.xml"), dateisperre).setVisible(true);
            } catch (Exception fehler) {
                if (dateisperre != null) {
                    try { dateisperre.close(); } catch (IOException e) { fehler.addSuppressed(e); }
                }
                fehler.printStackTrace();
                String grund = fehler.getMessage();
                if (grund == null || grund.isBlank()) grund = fehler.getClass().getSimpleName();
                Throwable ursache = fehler.getCause();
                if (ursache != null) {
                    grund += "\nUrsache: " + ursache.getClass().getSimpleName()
                            + (ursache.getMessage() == null ? "" : " – " + ursache.getMessage());
                }
                for (StackTraceElement stelle : fehler.getStackTrace()) {
                    if (stelle.getClassName().equals(Notenbuch.class.getName())) {
                        grund += "\nStelle: " + stelle.getClassName() + ".java:" + stelle.getLineNumber();
                        break;
                    }
                }
                JOptionPane.showMessageDialog(null, grund,
                        "Notenbuch konnte nicht starten", JOptionPane.ERROR_MESSAGE);
            }
        });
    }
}
