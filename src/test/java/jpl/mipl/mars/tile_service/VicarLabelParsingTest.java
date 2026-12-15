package jpl.mipl.mars.tile_service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

/**
 * {@link Finder#parseVicarHeaders} against the rules of "The VICAR file format" (R. Deen),
 * https://nasa-ammos.github.io/VICAR-DOCS/external/VICAR_file_fmt.pdf.
 *
 * <p>Each check gives label text and the items expected from it, written as {@code NAME=Type:value}, with a list
 * as {@code NAME=Type[Type:value;...]}, so that the type a value was read as is checked along with the value.
 */
class VicarLabelParsingTest {

    private static String show(Object v) {
        if (v instanceof Object[]) {
            var sb = new StringBuilder(v.getClass().getComponentType().getSimpleName() + "[");
            for (Object o : (Object[])v) {
                sb.append(show(o)).append(';');
            }
            return sb + "]";
        }
        return v.getClass().getSimpleName() + ":" + v;
    }

    /** The items read from label text, separated by spaces. */
    private static String read(String txt) throws IOException {
        var headers = new ArrayList<Finder.VicarHeader>();
        Finder.parseVicarHeaders(txt, headers);
        var sb = new StringBuilder();
        for (var h : headers) {
            sb.append(h.name).append('=').append(show(h.val)).append(' ');
        }
        return sb.toString().trim();
    }

    private static void check(String txt, String want) throws IOException {
        assertEquals(want, read(txt), () -> "label text: " + txt.replace("\0", "\\0"));
    }

    @Test
    void examplesInTheFormatDocument() throws IOException {
        check("FORMAT='BYTE'", "FORMAT=String:BYTE");
        check("LATITUDE=45.3", "LATITUDE=Double:45.3");
        check("COORDS=(5.7,-3.2E+2)", "COORDS=Double[Double:5.7;Double:-320.0;]");
        check("COMMENTS=('Wow, this is a comment!', 'This can''t be real')",
              "COMMENTS=String[String:Wow, this is a comment!;String:This can't be real;]");
        check("EXTRA_SPACES =    (    1,   2,3,\n        4      ,    -5  )",
              "EXTRA_SPACES=Integer[Integer:1;Integer:2;Integer:3;Integer:4;Integer:-5;]");
        check("PROPERTY='MAP'  PROJECTION='mercator'  LAT=34.2  LON=177.221",
              "PROPERTY=String:MAP PROJECTION=String:mercator LAT=Double:34.2 LON=Double:177.221");
        check("BHOST='VAX-VMS'  BLTYPE=''   N4=0", "BHOST=String:VAX-VMS BLTYPE=String: N4=Integer:0");
    }

    @Test
    void labelSizeIsNotAnItem() throws IOException {
        check("LBLSIZE=1024", "");
        check("LBLSIZE=1024 NL=10", "NL=Integer:10");
    }

    @Test
    void integers() throws IOException {
        check("A=+5 B=-0 C=007", "A=Integer:5 B=Integer:0 C=Integer:7");
    }

    @Test
    void integerTooLargeFor32BitsIsAnError() {
        assertThrows(IOException.class, () -> read("BIG=99999999999"));
    }

    @Test
    void realsHaveADecimalPointOrAnExponent() throws IOException {
        check("A=136.741 B=-13.54 C=5. D=.5 E=+.5E1",
              "A=Double:136.741 B=Double:-13.54 C=Double:5.0 D=Double:0.5 E=Double:5.0");
    }

    /** A value such as -8e-09 was dropped along with its keyword; a real with a decimal point was cut to an integer. */
    @Test
    void exponentWithoutADecimalPoint() throws IOException {
        check("A=1e5 B=-8e-09 C=1E+02", "A=Double:100000.0 B=Double:-8.0E-9 C=Double:100.0");
        check("M7=(-8e-09,1e-08,-2.9e-08)", "M7=Double[Double:-8.0E-9;Double:1.0E-8;Double:-2.9E-8;]");
    }

    @Test
    void exponentWrittenWithD() throws IOException {
        check("A=1.5D+2 B=2d3", "A=Double:150.0 B=Double:2000.0");
    }

    @Test
    void quotedStrings() throws IOException {
        check("A='' B='''' C='a=b (c,d)' D='X=1'", "A=String: B=String:' C=String:a=b (c,d) D=String:X=1");
        check("TASK='T' USER='u' DAT_TIM='Sat Sep  6 11:18:49 2025'",
              "TASK=String:T USER=String:u DAT_TIM=String:Sat Sep  6 11:18:49 2025");
    }

    @Test
    void stringsWithoutQuotes() throws IOException {
        check("FORMAT=BYTE ORG=BSQ NL=10", "FORMAT=String:BYTE ORG=String:BSQ NL=Integer:10");
        check("HOST=VAX-VMS", "HOST=String:VAX-VMS");
        check("L=(BSQ, BIL ,BIP)", "L=String[String:BSQ;String:BIL;String:BIP;]");
    }

    /** A value is one word: digits followed by letters are a string, not a number with something after it. */
    @Test
    void aWordThatOnlyStartsLikeANumberIsAString() throws IOException {
        check("X=12AB", "X=String:12AB");
    }

    /** Without quotes, a word that could be part of a number (digits and E or D only) is not taken as a string. */
    @Test
    void unquotedWordsThatLookLikeNumbersAreSkipped() throws IOException {
        check("Y=1E Z=E W=DE OK=1", "OK=Integer:1");
    }

    @Test
    void spacesAroundTheEqualsSign() throws IOException {
        check("A = 'x'   B   =   2", "A=String:x B=Integer:2");
    }

    @Test
    void keywordWithoutAValue() throws IOException {
        check("A= B=5", "B=Integer:5");
        check("A=B=5", "B=Integer:5");
    }

    @Test
    void lists() throws IOException {
        check("H=( 'a' , 'b' )", "H=String[String:a;String:b;]");
        check("E=() F=( )", "E=String[] F=String[]");
        check("G=(1,)", "G=Integer[Integer:1;]");
    }

    /** Beyond the document: a writer using %g prints a whole real without a decimal point. */
    @Test
    void listOfIntegersAndRealsIsAListOfReals() throws IOException {
        check("MIX=(1, 2.5, 3)", "MIX=Double[Double:1.0;Double:2.5;Double:3.0;]");
    }

    @Test
    void listsThatAreNotWellFormedAreSkipped() throws IOException {
        check("BAD=(1,'a') OK=1", "OK=Integer:1");
        check("BAD=(1 2) OK=1", "OK=Integer:1");
        check("OPEN=(1,2 OK=3", "OK=Integer:3");
    }

    @Test
    void stringThatIsNeverClosedIsSkipped() throws IOException {
        check("OPEN='abc OK=3", "OK=Integer:3");
    }

    @Test
    void labelEndsAtTheFirstZeroByte() throws IOException {
        check("A=1 \0 B=2", "A=Integer:1");
        check("A=1\0\0\0\0garbage C=3", "A=Integer:1");
    }

    @Test
    void emptyLabelAndStrayText() throws IOException {
        check("", "");
        check("   ", "");
        check("junk words here A=1 = = ) ( , B=2", "A=Integer:1 B=Integer:2");
    }

    /**
     * The length of a list must not matter: 200,000 names (11 MB) are read on a thread with a 128 KB stack. The
     * reader this one replaced overflowed the default stack on a list a fraction of this size.
     */
    @Test
    void longListOnASmallStack() throws InterruptedException {
        var txt = new StringBuilder("IDS=(");
        for (int i = 0; i < 200_000; i++) {
            txt.append(i > 0 ? "," : "").append("'NLF_1622_0810932557_261ECM_N0790198NCAM00501_01_295J01'");
        }
        String label = txt.append(") LAST=1").toString();

        var result = new AtomicReference<Object>();
        var thread = new Thread(null, () -> {
            try {
                var headers = new ArrayList<Finder.VicarHeader>();
                Finder.parseVicarHeaders(label, headers);
                result.set(headers);
            } catch (Throwable t) {
                result.set(t);
            }
        }, "small-stack", 128 * 1024);
        thread.start();
        thread.join();

        assertTrue(result.get() instanceof ArrayList, () -> "reading failed: " + result.get());
        @SuppressWarnings("unchecked")
        var headers = (ArrayList<Finder.VicarHeader>)result.get();
        assertEquals(2, headers.size());
        assertEquals("IDS", headers.get(0).name);
        assertEquals(200_000, ((String[])headers.get(0).val).length);
        assertEquals("LAST", headers.get(1).name);
        assertEquals(1, headers.get(1).val);
    }

    /** Deciding that a long run of digits is not a number must take time in proportion to its length. */
    @Test
    void longRunOfDigitsThatIsNotANumber() {
        String digits = "9".repeat(200_000);
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            //compared as lengths, so that a failure does not print the digits
            assertEquals(("X=String:" + digits + "A OK=Integer:1").length(), read("X=" + digits + "A OK=1").length());
            assertEquals("OK=Integer:1", read("X=" + digits + "." + digits + "E+" + digits + "E OK=1"));
            assertEquals("OK=Integer:1", read("X=(" + digits + "E" + digits + "E) OK=1"));
        });
    }

    @Test
    void longStringAndLongListOfNumbers() throws IOException {
        var headers = new ArrayList<Finder.VicarHeader>();
        Finder.parseVicarHeaders("S='" + "x".repeat(5_000_000) + "' N=(" + "1,".repeat(1_000_000) + "2) LAST=1", headers);
        assertEquals(3, headers.size());
        assertEquals(5_000_000, ((String)headers.get(0).val).length());
        assertEquals(1_000_001, ((Integer[])headers.get(1).val).length);
        assertEquals(1, headers.get(2).val);
    }

    private static String labelJson(String txt) throws IOException {
        var headers = new ArrayList<Finder.VicarHeader>();
        Finder.parseVicarHeaders(txt, headers);
        return Finder.labelJson(headers).toString();
    }

    /** Every group is reported, including the last, which no later PROPERTY or TASK closes. */
    @Test
    void lastTaskIsReported() throws IOException {
        assertEquals("{\"system\":{\"NL\":8},"
                     + "\"properties\":{\"IDENTIFICATION\":{\"ID\":\"A\"},\"CAMERA\":{\"EXPOSURE\":1.5}},"
                     + "\"tasks\":[{\"TASK\":\"GEN\",\"USER\":\"me\"},{\"TASK\":\"STRETCH\",\"USER\":\"you\"}]}",
                     labelJson("NL=8 PROPERTY='IDENTIFICATION' ID='A' PROPERTY='CAMERA' EXPOSURE=1.5 "
                               + "TASK='GEN' USER='me' TASK='STRETCH' USER='you'"));
    }

    @Test
    void lastPropertyOfALabelWithoutTasksIsReported() throws IOException {
        assertEquals("{\"system\":{},\"properties\":{\"A\":{\"X\":1},\"B\":{\"Y\":2}},\"tasks\":[]}",
                     labelJson("PROPERTY='A' X=1 PROPERTY='B' Y=2"));
    }

    @Test
    void groupNamedWithoutQuotes() throws IOException {
        assertEquals("{\"system\":{},\"properties\":{\"MAP\":{\"LAT\":34.2}},\"tasks\":[]}",
                     labelJson("PROPERTY=MAP LAT=34.2"));
    }
}
