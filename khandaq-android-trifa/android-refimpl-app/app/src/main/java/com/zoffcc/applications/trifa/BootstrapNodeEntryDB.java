/**
 * [TRIfA], Java part of Tox Reference Implementation for Android
 * Copyright (C) 2017 Zoff <zoff@zoff.cc>
 * <p>
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU General Public License
 * version 2 as published by the Free Software Foundation.
 * <p>
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License
 * along with this program; if not, write to the
 * Free Software Foundation, Inc., 51 Franklin Street, Fifth Floor,
 * Boston, MA  02110-1301, USA.
 */

package com.zoffcc.applications.trifa;

import android.util.Log;

import com.zoffcc.applications.sorm.Column;
import com.zoffcc.applications.sorm.PrimaryKey;
import com.zoffcc.applications.sorm.Table;

import java.io.DataInputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import static com.zoffcc.applications.trifa.HelperGeneric.validate_ipv4;
import static com.zoffcc.applications.trifa.MainActivity.PREF__orbot_enabled;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TOX_NODELIST_HOST;
import static com.zoffcc.applications.trifa.TRIFAGlobals.bootstrap_node_list;
import static com.zoffcc.applications.trifa.TRIFAGlobals.tcprelay_node_list;
import static com.zoffcc.applications.trifa.TorHelper.TorResolve;
import static com.zoffcc.applications.trifa.TorHelper.TorSocket;
import static com.zoffcc.applications.trifa.TrifaToxService.orma;

@Table
public class BootstrapNodeEntryDB extends com.zoffcc.applications.sorm.BootstrapNodeEntryDB
{
    static final String TAG = "trifa.BtpNodeEDB";

    @PrimaryKey(autoincrement = true, auto = true)
    long id;

    @Column(indexed = true, helpers = Column.Helpers.ALL)
    long num;

    @Column(indexed = true, helpers = Column.Helpers.ALL)
    boolean udp_node; // true -> UDP bootstrap node, false -> TCP relay node

    @Column(indexed = true, helpers = Column.Helpers.ALL)
    String ip;

    @Column(indexed = true, helpers = Column.Helpers.ALL)
    long port;

    @Column(indexed = true, helpers = Column.Helpers.ALL)
    String key_hex;

    // ______@@SORMA_END@@______

    @Override
    public String toString()
    {
        // return "" + num + ":" + ip + " port=" + port + " udp_node=" + udp_node + " key_hex=" + key_hex;
        // return "" + num + ":" + ip + " port=" + port + " udp_node="+  udp_node;
        return "" + num + ":" + ip + " port=" + port + " udp_node=" + udp_node + "\n";
    }

    public long get_port()
    {
        return port;
    }

    public String get_ip()
    {
        return ip;
    }

    static void insert_node_into_db_real(com.zoffcc.applications.sorm.BootstrapNodeEntryDB n)
    {
        if (orma == null)
        {
            return;
        }
        try
        {
            orma.insertIntoBootstrapNodeEntryDB(n);
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    // @generated-bootstrap-defaults:begin
    // Written by scripts/sync-android-bootstrap-nodes.py from config/khandaq_bootstrap_nodes.json with the
    // seed rows below. How the platforms use them: docs/NETWORK.md, "Bootstrap list, tiers and the fast set".

    // Raised by the generator whenever the default seed rows change, so an install can tell that the
    // tables it seeded are stale.
    public static final int DEFAULTS_VERSION = 1;

    // Every default node, in list order: {public_key, tier, asn}.
    public static final String[][] DEFAULT_NODE_INFO = {
            {"B5FFECB4E4C26409EBB88DB35793E7B39BFA3BA12AC04C096950CB842E3E130A", "ru", "210079"},
            {"DA98A4C0CD7473A133E115FEA2EBDAEEA2EF4F79FD69325FC070DA4DE4BA3238", "ru", "41733"},
            {"197F746696062FA3BD07BB3BC0656ABD6692B4DAA27DACF0F474754F2B09B060", "other", "56067"},
            {"2C0F90965134C7BEFAFE72B077A19221628D7045BB51C1165A2C75CDB2B32634", "other", "207375"},
            {"3F0A45A268367C1BEA652F258C85F4A66DA76BCAA667A49E770BCC4917AB6A25", "other", "3462"},
            {"B0DC07EA0E594C012D03AEE52B8A9FD579C8982575B1DFD2A145878967E27C32", "other", "265958"},
            {"B5E7DAC610DBDE55F359C7F8690B294C8E4FCEC4385DE9525DBFA5523EAD9D53", "other", "198966"},
            {"F76A11284547163889DDC89A7738CF271797BF5E5E220643E97AD3C7E7903D55", "hosting", "63949"},
            {"96B66D300BA2B59B98FC42DB1325E7092388F0379593E680ABDBEA03B9C9CE03", "hosting", "24940"},
            {"DA2BD927E01CD05EBCC2574EBE5BEBB10FF59AE0B2105A7D1E2B40E49BB20239", "hosting", "63949"},
            {"F4FC9398B7167668ED2BCF85634E04D4CDCDD2F95DA5F305BD234888B6E6A771", "hosting", "16276"},
            {"2A9F7A620581D5D1B09B004624559211C5ED3D1D712E8066ACDB0896A7335705", "hosting", "9009"},
            {"B3E5FA80DC8EBD1149AD2AB35ED8B85BD546DEDE261CA593234C619249419506", "hosting", "24940"},
            {"DCD342A0D5E2AA8E35C2BD2C7988F906EEB631B35100170A7F30E77D7F596442", "hosting", "16276"},
            {"70EA214FDE161E7432530605213F18F7427DC773E276B3E317A07531F548545F", "hosting", "24940"},
            {"7E5668E0EE09E19F320AD47902419331FFEE147BB3606769CFBE921A2A2FD34C", "hosting", "16276"},
            {"D46E97CF995DC1820B92B7D899E152A217D36ABE22730FEA4B6BF1BFC06C617C", "hosting", "63949"},
    };

    // The fast set, one row per address, in list order: {ip, udp_port, public_key, tcp_ports, tier, asn}.
    // udp_port is "0" when the node did not answer UDP at the scan; tcp_ports are comma-separated, in
    // the order to rotate through.
    public static final String[][] FAST_NODES = {
            {"95.181.230.108", "33445", "B5FFECB4E4C26409EBB88DB35793E7B39BFA3BA12AC04C096950CB842E3E130A", "3389,33445", "ru", "210079"},
            {"2a03:c980:db:5d::", "33445", "B5FFECB4E4C26409EBB88DB35793E7B39BFA3BA12AC04C096950CB842E3E130A", "3389,33445", "ru", "210079"},
            {"5.19.249.240", "0", "DA98A4C0CD7473A133E115FEA2EBDAEEA2EF4F79FD69325FC070DA4DE4BA3238", "3389,38296", "ru", "41733"},
            {"119.59.101.63", "33445", "197F746696062FA3BD07BB3BC0656ABD6692B4DAA27DACF0F474754F2B09B060", "443,33445", "other", "56067"},
            {"86.107.187.54", "33445", "2C0F90965134C7BEFAFE72B077A19221628D7045BB51C1165A2C75CDB2B32634", "3389,33445", "other", "207375"},
            {"2a00:bba0:1204:3700:c68c:1409:d3b6:ef54", "33445", "2C0F90965134C7BEFAFE72B077A19221628D7045BB51C1165A2C75CDB2B32634", "3389,33445", "other", "207375"},
            {"114.35.245.150", "33445", "3F0A45A268367C1BEA652F258C85F4A66DA76BCAA667A49E770BCC4917AB6A25", "3389,33445", "other", "3462"},
            {"2001:b011:4006:d615::b", "33445", "3F0A45A268367C1BEA652F258C85F4A66DA76BCAA667A49E770BCC4917AB6A25", "3389,33445", "other", "3462"},
            {"139.162.110.188", "33445", "F76A11284547163889DDC89A7738CF271797BF5E5E220643E97AD3C7E7903D55", "443,3389,33445", "hosting", "63949"},
            {"2400:8902::f03c:93ff:fe69:bf77", "33445", "F76A11284547163889DDC89A7738CF271797BF5E5E220643E97AD3C7E7903D55", "443,3389,33445", "hosting", "63949"},
            {"188.245.84.166", "33445", "96B66D300BA2B59B98FC42DB1325E7092388F0379593E680ABDBEA03B9C9CE03", "443,3389,33445", "hosting", "24940"},
            {"172.104.215.182", "33445", "DA2BD927E01CD05EBCC2574EBE5BEBB10FF59AE0B2105A7D1E2B40E49BB20239", "443,3389,33445", "hosting", "63949"},
            {"2600:3c03::f03c:93ff:fe7f:6096", "33445", "DA2BD927E01CD05EBCC2574EBE5BEBB10FF59AE0B2105A7D1E2B40E49BB20239", "443,3389,33445", "hosting", "63949"},
    };
    // @generated-bootstrap-defaults:end

    public static void insert_default_udp_nodes_into_db()
    {
        com.zoffcc.applications.sorm.BootstrapNodeEntryDB n;
        int num_ = 0;
        // @formatter:off
        // Written by scripts/sync-android-bootstrap-nodes.py from config/khandaq_bootstrap_nodes.json, in list
        // order (docs/NETWORK.md). Change the registry and run the script: a row edited here fails the gate.
        // Self-hosted bootstrap*.khandaq.org nodes removed: rely on the proven public Tox DHT below.
        n = BootstrapNodeEntryDB_(true, num_, "95.181.230.108",33445,"B5FFECB4E4C26409EBB88DB35793E7B39BFA3BA12AC04C096950CB842E3E130A");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(true, num_, "2a03:c980:db:5d::",33445,"B5FFECB4E4C26409EBB88DB35793E7B39BFA3BA12AC04C096950CB842E3E130A");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(true, num_, "119.59.101.63",33445,"197F746696062FA3BD07BB3BC0656ABD6692B4DAA27DACF0F474754F2B09B060");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(true, num_, "86.107.187.54",33445,"2C0F90965134C7BEFAFE72B077A19221628D7045BB51C1165A2C75CDB2B32634");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(true, num_, "2a00:bba0:1204:3700:c68c:1409:d3b6:ef54",33445,"2C0F90965134C7BEFAFE72B077A19221628D7045BB51C1165A2C75CDB2B32634");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(true, num_, "114.35.245.150",33445,"3F0A45A268367C1BEA652F258C85F4A66DA76BCAA667A49E770BCC4917AB6A25");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(true, num_, "2001:b011:4006:d615::b",33445,"3F0A45A268367C1BEA652F258C85F4A66DA76BCAA667A49E770BCC4917AB6A25");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(true, num_, "91.146.66.26",33445,"B5E7DAC610DBDE55F359C7F8690B294C8E4FCEC4385DE9525DBFA5523EAD9D53");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(true, num_, "139.162.110.188",33445,"F76A11284547163889DDC89A7738CF271797BF5E5E220643E97AD3C7E7903D55");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(true, num_, "2400:8902::f03c:93ff:fe69:bf77",33445,"F76A11284547163889DDC89A7738CF271797BF5E5E220643E97AD3C7E7903D55");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(true, num_, "188.245.84.166",33445,"96B66D300BA2B59B98FC42DB1325E7092388F0379593E680ABDBEA03B9C9CE03");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(true, num_, "172.104.215.182",33445,"DA2BD927E01CD05EBCC2574EBE5BEBB10FF59AE0B2105A7D1E2B40E49BB20239");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(true, num_, "2600:3c03::f03c:93ff:fe7f:6096",33445,"DA2BD927E01CD05EBCC2574EBE5BEBB10FF59AE0B2105A7D1E2B40E49BB20239");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(true, num_, "51.79.254.78",33445,"F4FC9398B7167668ED2BCF85634E04D4CDCDD2F95DA5F305BD234888B6E6A771");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(true, num_, "2402:1f00:8000:800::328f",33445,"F4FC9398B7167668ED2BCF85634E04D4CDCDD2F95DA5F305BD234888B6E6A771");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(true, num_, "188.214.122.30",33445,"2A9F7A620581D5D1B09B004624559211C5ED3D1D712E8066ACDB0896A7335705");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(true, num_, "49.12.229.145",33445,"B3E5FA80DC8EBD1149AD2AB35ED8B85BD546DEDE261CA593234C619249419506");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(true, num_, "2a01:4f8:c2c:89f7::1",33445,"B3E5FA80DC8EBD1149AD2AB35ED8B85BD546DEDE261CA593234C619249419506");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(true, num_, "141.95.53.16",33445,"DCD342A0D5E2AA8E35C2BD2C7988F906EEB631B35100170A7F30E77D7F596442");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(true, num_, "2001:41d0:701:1100::77f3",33445,"DCD342A0D5E2AA8E35C2BD2C7988F906EEB631B35100170A7F30E77D7F596442");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(true, num_, "49.13.50.193",33445,"70EA214FDE161E7432530605213F18F7427DC773E276B3E317A07531F548545F");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(true, num_, "2a01:4f8:c012:cb9::1",33445,"70EA214FDE161E7432530605213F18F7427DC773E276B3E317A07531F548545F");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(true, num_, "144.217.167.73",33445,"7E5668E0EE09E19F320AD47902419331FFEE147BB3606769CFBE921A2A2FD34C");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(true, num_, "172.105.109.31",33445,"D46E97CF995DC1820B92B7D899E152A217D36ABE22730FEA4B6BF1BFC06C617C");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(true, num_, "2600:3c04::f03c:92ff:fe30:5df",33445,"D46E97CF995DC1820B92B7D899E152A217D36ABE22730FEA4B6BF1BFC06C617C");insert_node_into_db_real(n);num_++;
        // @formatter:on
    }

    public static void insert_default_tcprelay_nodes_into_db()
    {
        com.zoffcc.applications.sorm.BootstrapNodeEntryDB n;
        int num_ = 0;
        // @formatter:off
        // Written by scripts/sync-android-bootstrap-nodes.py from config/khandaq_bootstrap_nodes.json, in list
        // order (docs/NETWORK.md). Change the registry and run the script: a row edited here fails the gate.
        // Self-hosted bootstrap*.khandaq.org TCP relays removed: rely on the proven public Tox relays below.
        n = BootstrapNodeEntryDB_(false, num_, "95.181.230.108",3389,"B5FFECB4E4C26409EBB88DB35793E7B39BFA3BA12AC04C096950CB842E3E130A");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "95.181.230.108",33445,"B5FFECB4E4C26409EBB88DB35793E7B39BFA3BA12AC04C096950CB842E3E130A");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "2a03:c980:db:5d::",3389,"B5FFECB4E4C26409EBB88DB35793E7B39BFA3BA12AC04C096950CB842E3E130A");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "2a03:c980:db:5d::",33445,"B5FFECB4E4C26409EBB88DB35793E7B39BFA3BA12AC04C096950CB842E3E130A");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "5.19.249.240",3389,"DA98A4C0CD7473A133E115FEA2EBDAEEA2EF4F79FD69325FC070DA4DE4BA3238");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "5.19.249.240",38296,"DA98A4C0CD7473A133E115FEA2EBDAEEA2EF4F79FD69325FC070DA4DE4BA3238");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "119.59.101.63",443,"197F746696062FA3BD07BB3BC0656ABD6692B4DAA27DACF0F474754F2B09B060");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "119.59.101.63",33445,"197F746696062FA3BD07BB3BC0656ABD6692B4DAA27DACF0F474754F2B09B060");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "86.107.187.54",3389,"2C0F90965134C7BEFAFE72B077A19221628D7045BB51C1165A2C75CDB2B32634");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "86.107.187.54",33445,"2C0F90965134C7BEFAFE72B077A19221628D7045BB51C1165A2C75CDB2B32634");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "2a00:bba0:1204:3700:c68c:1409:d3b6:ef54",3389,"2C0F90965134C7BEFAFE72B077A19221628D7045BB51C1165A2C75CDB2B32634");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "2a00:bba0:1204:3700:c68c:1409:d3b6:ef54",33445,"2C0F90965134C7BEFAFE72B077A19221628D7045BB51C1165A2C75CDB2B32634");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "114.35.245.150",3389,"3F0A45A268367C1BEA652F258C85F4A66DA76BCAA667A49E770BCC4917AB6A25");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "114.35.245.150",33445,"3F0A45A268367C1BEA652F258C85F4A66DA76BCAA667A49E770BCC4917AB6A25");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "2001:b011:4006:d615::b",3389,"3F0A45A268367C1BEA652F258C85F4A66DA76BCAA667A49E770BCC4917AB6A25");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "2001:b011:4006:d615::b",33445,"3F0A45A268367C1BEA652F258C85F4A66DA76BCAA667A49E770BCC4917AB6A25");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "2804:406c:d02d:5801:5804:e0ff:fef2:6615",3389,"B0DC07EA0E594C012D03AEE52B8A9FD579C8982575B1DFD2A145878967E27C32");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "2804:406c:d02d:5801:5804:e0ff:fef2:6615",33445,"B0DC07EA0E594C012D03AEE52B8A9FD579C8982575B1DFD2A145878967E27C32");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "139.162.110.188",443,"F76A11284547163889DDC89A7738CF271797BF5E5E220643E97AD3C7E7903D55");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "139.162.110.188",3389,"F76A11284547163889DDC89A7738CF271797BF5E5E220643E97AD3C7E7903D55");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "139.162.110.188",33445,"F76A11284547163889DDC89A7738CF271797BF5E5E220643E97AD3C7E7903D55");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "2400:8902::f03c:93ff:fe69:bf77",443,"F76A11284547163889DDC89A7738CF271797BF5E5E220643E97AD3C7E7903D55");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "2400:8902::f03c:93ff:fe69:bf77",3389,"F76A11284547163889DDC89A7738CF271797BF5E5E220643E97AD3C7E7903D55");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "2400:8902::f03c:93ff:fe69:bf77",33445,"F76A11284547163889DDC89A7738CF271797BF5E5E220643E97AD3C7E7903D55");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "188.245.84.166",443,"96B66D300BA2B59B98FC42DB1325E7092388F0379593E680ABDBEA03B9C9CE03");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "188.245.84.166",3389,"96B66D300BA2B59B98FC42DB1325E7092388F0379593E680ABDBEA03B9C9CE03");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "188.245.84.166",33445,"96B66D300BA2B59B98FC42DB1325E7092388F0379593E680ABDBEA03B9C9CE03");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "172.104.215.182",443,"DA2BD927E01CD05EBCC2574EBE5BEBB10FF59AE0B2105A7D1E2B40E49BB20239");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "172.104.215.182",3389,"DA2BD927E01CD05EBCC2574EBE5BEBB10FF59AE0B2105A7D1E2B40E49BB20239");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "172.104.215.182",33445,"DA2BD927E01CD05EBCC2574EBE5BEBB10FF59AE0B2105A7D1E2B40E49BB20239");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "2600:3c03::f03c:93ff:fe7f:6096",443,"DA2BD927E01CD05EBCC2574EBE5BEBB10FF59AE0B2105A7D1E2B40E49BB20239");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "2600:3c03::f03c:93ff:fe7f:6096",3389,"DA2BD927E01CD05EBCC2574EBE5BEBB10FF59AE0B2105A7D1E2B40E49BB20239");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "2600:3c03::f03c:93ff:fe7f:6096",33445,"DA2BD927E01CD05EBCC2574EBE5BEBB10FF59AE0B2105A7D1E2B40E49BB20239");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "51.79.254.78",3389,"F4FC9398B7167668ED2BCF85634E04D4CDCDD2F95DA5F305BD234888B6E6A771");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "51.79.254.78",33445,"F4FC9398B7167668ED2BCF85634E04D4CDCDD2F95DA5F305BD234888B6E6A771");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "2402:1f00:8000:800::328f",3389,"F4FC9398B7167668ED2BCF85634E04D4CDCDD2F95DA5F305BD234888B6E6A771");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "2402:1f00:8000:800::328f",33445,"F4FC9398B7167668ED2BCF85634E04D4CDCDD2F95DA5F305BD234888B6E6A771");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "188.214.122.30",3389,"2A9F7A620581D5D1B09B004624559211C5ED3D1D712E8066ACDB0896A7335705");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "188.214.122.30",33445,"2A9F7A620581D5D1B09B004624559211C5ED3D1D712E8066ACDB0896A7335705");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "49.12.229.145",3389,"B3E5FA80DC8EBD1149AD2AB35ED8B85BD546DEDE261CA593234C619249419506");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "49.12.229.145",33445,"B3E5FA80DC8EBD1149AD2AB35ED8B85BD546DEDE261CA593234C619249419506");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "2a01:4f8:c2c:89f7::1",3389,"B3E5FA80DC8EBD1149AD2AB35ED8B85BD546DEDE261CA593234C619249419506");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "2a01:4f8:c2c:89f7::1",33445,"B3E5FA80DC8EBD1149AD2AB35ED8B85BD546DEDE261CA593234C619249419506");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "141.95.53.16",3389,"DCD342A0D5E2AA8E35C2BD2C7988F906EEB631B35100170A7F30E77D7F596442");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "141.95.53.16",33445,"DCD342A0D5E2AA8E35C2BD2C7988F906EEB631B35100170A7F30E77D7F596442");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "2001:41d0:701:1100::77f3",3389,"DCD342A0D5E2AA8E35C2BD2C7988F906EEB631B35100170A7F30E77D7F596442");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "2001:41d0:701:1100::77f3",33445,"DCD342A0D5E2AA8E35C2BD2C7988F906EEB631B35100170A7F30E77D7F596442");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "49.13.50.193",3389,"70EA214FDE161E7432530605213F18F7427DC773E276B3E317A07531F548545F");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "49.13.50.193",33445,"70EA214FDE161E7432530605213F18F7427DC773E276B3E317A07531F548545F");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "2a01:4f8:c012:cb9::1",3389,"70EA214FDE161E7432530605213F18F7427DC773E276B3E317A07531F548545F");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "2a01:4f8:c012:cb9::1",33445,"70EA214FDE161E7432530605213F18F7427DC773E276B3E317A07531F548545F");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "144.217.167.73",3389,"7E5668E0EE09E19F320AD47902419331FFEE147BB3606769CFBE921A2A2FD34C");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "144.217.167.73",33445,"7E5668E0EE09E19F320AD47902419331FFEE147BB3606769CFBE921A2A2FD34C");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "172.105.109.31",33445,"D46E97CF995DC1820B92B7D899E152A217D36ABE22730FEA4B6BF1BFC06C617C");insert_node_into_db_real(n);num_++;
        n = BootstrapNodeEntryDB_(false, num_, "2600:3c04::f03c:92ff:fe30:5df",33445,"D46E97CF995DC1820B92B7D899E152A217D36ABE22730FEA4B6BF1BFC06C617C");insert_node_into_db_real(n);num_++;
        // @formatter:on
    }

    public static com.zoffcc.applications.sorm.BootstrapNodeEntryDB BootstrapNodeEntryDB_(boolean udp_node_, int num_, String ip_, long port_, String key_hex_)
    {
        com.zoffcc.applications.sorm.BootstrapNodeEntryDB n = new com.zoffcc.applications.sorm.BootstrapNodeEntryDB();
        n.num = num_;
        n.udp_node = udp_node_;
        n.ip = ip_;
        n.port = port_;
        n.key_hex = key_hex_;

        return n;
    }

    public static String dns_lookup_via_tor(String host_or_ip)
    {
        try
        {
            if (host_or_ip.equals("127.0.0.1"))
            {
                Log.i(TAG, "dns_lookup_via_tor:TorResolve:" + host_or_ip + " == 127.0.0.1");
                return "127.0.0.1";
            }
            else if (validate_ipv4(host_or_ip))
            {
                Log.i(TAG, "dns_lookup_via_tor:TorResolve:" + host_or_ip + " is already an IPv4 address");
                return host_or_ip;
            }

            // TODO: TorResolve can NOT resolve IPv6 address like its written now
            String IP_address = TorResolve(host_or_ip);
            Log.i(TAG, "dns_lookup_via_tor:TorResolve:" + host_or_ip + " -> " + IP_address);

            if ((IP_address == null) || (IP_address.equals("")))
            {
                // if there is some error, use localhost -> which kind of disables this host
                Log.i(TAG, "dns_lookup_via_tor:EE2:IP_address=" + IP_address);
                return "127.0.0.1";
            }
            else
            {
                return IP_address;
            }
        }
        catch (Exception e)
        {
            // if there is some error, use localhost -> which kind of disables this host
            e.printStackTrace();
            Log.i(TAG, "dns_lookup_via_tor:EE1:" + e.getMessage());
            return "127.0.0.1";
        }
    }

    // KHANDAQ (RU 2026-11, docs/NETWORK.md): the g_opts key of the DEFAULTS_VERSION the node tables were seeded with.
    static final String DEFAULTS_VERSION_KEY = "bootstrap_defaults_version";
    private static volatile boolean defaults_checked = false;

    /** True when tables seeded with {@code stored} (null: before versions existed) are not today's defaults. */
    static boolean defaults_stale(final String stored)
    {
        return !String.valueOf(DEFAULTS_VERSION).equals(stored == null ? null : stored.trim());
    }

    /**
     * KHANDAQ (RU 2026-11, docs/NETWORK.md): the tables used to be seeded once, so an install kept the list it was
     * first given. Tables that hold another DEFAULTS_VERSION, or none, are seeded again, both at once, once per
     * process. The person's own bootstrap nodes (OwnBootstrapNodesStore, task 45) live in the preferences, not in
     * these tables, and stay as they are.
     */
    static void reseed_defaults_if_stale()
    {
        if (defaults_checked || orma == null)
        {
            return;
        }
        synchronized (BootstrapNodeEntryDB.class)
        {
            if (defaults_checked)
            {
                return;
            }
            final String stored = HelperGeneric.get_g_opts(DEFAULTS_VERSION_KEY);
            if (defaults_stale(stored))
            {
                Log.i(TAG, "reseed_defaults_if_stale:stored=" + stored + " now=" + DEFAULTS_VERSION);
                reseed_defaults();
            }
            defaults_checked = true;
        }
    }

    /** Both tables back to the rows this build ships, and the version they are. */
    static void reseed_defaults()
    {
        synchronized (BootstrapNodeEntryDB.class)
        {
            try
            {
                orma.deleteFromBootstrapNodeEntryDB().execute();
                insert_default_udp_nodes_into_db();
                insert_default_tcprelay_nodes_into_db();
                HelperGeneric.set_g_opts(DEFAULTS_VERSION_KEY, String.valueOf(DEFAULTS_VERSION));
            }
            catch (Exception e)
            {
                Log.i(TAG, "reseed_defaults:EE:" + e.getMessage());
            }
        }
    }

    /** The rows of one table in list order, as stored (names included); seeds the table first when it is empty. */
    static List<com.zoffcc.applications.sorm.BootstrapNodeEntryDB> rows_from_db(final boolean udp)
    {
        reseed_defaults_if_stale();
        try
        {
            // One seeding at a time: a pass and the connection monitor's list may both find the table empty.
            synchronized (BootstrapNodeEntryDB.class)
            {
                if (orma.selectFromBootstrapNodeEntryDB().udp_nodeEq(udp).count() == 0)
                {
                    Log.i(TAG, "rows_from_db:seed udp=" + udp);
                    if (udp)
                    {
                        insert_default_udp_nodes_into_db();
                    }
                    else
                    {
                        insert_default_tcprelay_nodes_into_db();
                    }
                }
            }
            return orma.selectFromBootstrapNodeEntryDB().udp_nodeEq(udp).orderByNumAsc().toList();
        }
        catch (Exception e)
        {
            Log.i(TAG, "rows_from_db:EE:" + e.getMessage());
            return new ArrayList<>();
        }
    }

    public static void get_tcprelay_nodelist_from_db()
    {
        synchronized (tcprelay_node_list)
        {
            tcprelay_node_list.clear();

            // fill tcprelay_node_list with values from DB -----------------
            try
            {
                tcprelay_node_list.addAll(rows_from_db(false));
                Log.i(TAG, "get_tcprelay_nodelist_from_db:tcprelay_node_list.addAll " + tcprelay_node_list.size());

                if (PREF__orbot_enabled)
                {
                    Iterator i = tcprelay_node_list.iterator();
                    com.zoffcc.applications.sorm.BootstrapNodeEntryDB e2;
                    while (i.hasNext())
                    {
                        e2 = (com.zoffcc.applications.sorm.BootstrapNodeEntryDB) i.next();
                        e2.ip = dns_lookup_via_tor(e2.ip);

                    }
                }
            }
            catch (Exception e)
            {
            }
            // fill tcprelay_node_list with values from DB -----------------
        }
    }

    public static void get_udp_nodelist_from_db()
    {
        synchronized (bootstrap_node_list)
        {
            bootstrap_node_list.clear();

            // fill bootstrap_node_list with values from DB -----------------
            try
            {
                bootstrap_node_list.addAll(rows_from_db(true));
                Log.i(TAG, "get_udp_nodelist_from_db:bootstrap_node_list.addAll");

                if (PREF__orbot_enabled)
                {
                    Iterator i = bootstrap_node_list.iterator();
                    com.zoffcc.applications.sorm.BootstrapNodeEntryDB e2;
                    while (i.hasNext())
                    {
                        e2 = (com.zoffcc.applications.sorm.BootstrapNodeEntryDB) i.next();
                        e2.ip = dns_lookup_via_tor(e2.ip);
                    }
                }
            }
            catch (Exception e)
            {
            }
            // fill bootstrap_node_list with values from DB -----------------
        }
    }
}
