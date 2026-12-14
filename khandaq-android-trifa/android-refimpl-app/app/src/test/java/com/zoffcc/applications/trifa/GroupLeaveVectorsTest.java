package com.zoffcc.applications.trifa;

import org.khandaq.messenger.R;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-19, docs/GROUP-SETTINGS.md section 8): the 9 {@code leave} cases of tools/groups/group_settings_v2_vectors.json,
 * read from the repository, through GroupLeaveSteps step by step, as iOS (GroupSettingsContractTests) and the desktop
 * (test_airgroupleave) run them: the question asked, its words and its answers, whether the client leaves the group in
 * toxcore, and what stays (member, row, history, the field, the dossier's last action). Android ran none of them: its
 * tests read the words only. The words of the keys are GroupSettingsMenuVectorsTest's.
 */
public class GroupLeaveVectorsTest
{
    private static final String V2 = "../../../tools/groups/group_settings_v2_vectors.json";
    private static JsonObject doc;
    private static final Map<String, Integer> WORDS = new HashMap<>();

    static
    {
        WORDS.put("leaveTitle", R.string.air_group_leave_title_format);
        WORDS.put("leaveMessageOpen", R.string.air_group_leave_message);
        WORDS.put("leaveMessageInviteOnly", R.string.air_group_leave_message_invite_only);
        WORDS.put("leaveKeep", R.string.air_group_leave_keep);
        WORDS.put("leaveDelete", R.string.air_group_leave_delete);
        WORDS.put("deleteTitle", R.string.air_group_delete_title_format);
        WORDS.put("deleteMessage", R.string.air_group_delete_message);
        WORDS.put("delete", R.string.layout___delete);
        WORDS.put("cancel", R.string.cancel);
    }

    @BeforeClass
    public static void read() throws Exception
    {
        final File file = new File(V2);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        doc = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                        .getAsJsonObject();
        assertEquals(2, doc.get("contract_version").getAsInt());
    }

    @Test
    public void leaving_deleting_and_joining_again_are_what_the_leave_cases_say()
    {
        final JsonArray cases = doc.getAsJsonObject("cases").getAsJsonArray("leave");
        assertEquals(9, cases.size());
        for (final JsonElement element : cases)
        {
            final JsonObject c = element.getAsJsonObject();
            final String name = c.get("name").getAsString();
            final boolean inviteOnly = "inviteOnly".equals(c.get("privacy").getAsString());
            GroupLeaveSteps.State state = new GroupLeaveSteps.State(true, true, c.get("history").getAsInt());
            final JsonArray steps = c.getAsJsonArray("steps");
            final JsonArray expected = c.getAsJsonArray("expect");
            assertEquals(name, steps.size(), expected.size());
            for (int i = 0; i < steps.size(); i++)
            {
                final JsonObject step = steps.get(i).getAsJsonObject();
                final JsonObject expect = expected.get(i).getAsJsonObject();
                final String where = name + ", step " + (i + 1);
                final GroupLeaveSteps.Step taken = GroupLeaveSteps.step(state, event(step.get("event").getAsString()),
                                                                        choice(step));
                if (expect.get("ask").isJsonNull())
                {
                    assertEquals(where, GroupLeaveSteps.Ask.NONE, taken.ask);
                }
                else
                {
                    final JsonObject ask = expect.getAsJsonObject("ask");
                    assertEquals(where, (int) WORDS.get(ask.get("title").getAsString()), GroupLeaveSteps.title(taken.ask));
                    assertEquals(where, (int) WORDS.get(ask.get("message").getAsString()),
                                 GroupLeaveSteps.message(taken.ask, inviteOnly));
                    final List<Integer> actions = new ArrayList<>();
                    for (final JsonElement action : ask.getAsJsonArray("actions"))
                    {
                        actions.add(WORDS.get(action.getAsString()));
                    }
                    final List<Integer> said = new ArrayList<>();
                    for (final GroupLeaveSteps.Choice answer : GroupLeaveSteps.answers(taken.ask))
                    {
                        said.add(GroupLeaveSteps.answer(taken.ask, answer));
                    }
                    assertEquals(where, actions, said);
                }
                assertEquals(where, expect.get("leaves").getAsBoolean(), taken.leaves);
                assertEquals(where, expect.get("member").getAsBoolean(), taken.after.member);
                assertEquals(where, expect.get("row").getAsBoolean(), taken.after.row);
                assertEquals(where, expect.get("history").getAsInt(), taken.after.history);
                assertEquals(where, field(expect.get("field")), GroupLeaveSteps.field(taken.after));
                assertEquals(where, dossier(expect.get("dossier")), GroupLeaveSteps.dossierEnd(taken.after));
                // What a step deletes goes with its row.
                assertEquals(where, state.row && !taken.after.row, taken.deletes);
                state = taken.after;
            }
        }
    }

    @Test
    public void a_group_we_left_asks_nothing_of_leave_and_a_row_gone_nothing_of_delete()
    {
        final GroupLeaveSteps.State left = GroupLeaveSteps.State.listed(true);
        for (final GroupLeaveSteps.Choice choice : GroupLeaveSteps.Choice.values())
        {
            final GroupLeaveSteps.Step step = GroupLeaveSteps.step(left, GroupLeaveSteps.Event.LEAVE, choice);
            assertEquals(GroupLeaveSteps.Ask.NONE, step.ask);
            assertEquals(false, step.leaves || step.deletes);
            assertEquals(true, step.after.row && !step.after.member);
        }
        final GroupLeaveSteps.State gone = new GroupLeaveSteps.State(false, false, 0);
        assertEquals(GroupLeaveSteps.Ask.NONE,
                     GroupLeaveSteps.step(gone, GroupLeaveSteps.Event.DELETE, GroupLeaveSteps.Choice.DELETE).ask);
    }

    @Test
    public void the_chat_list_s_groups_show_as_the_cases_say()
    {
        // A group we are in: the field and Leave the group; one we left with its history: the bar and Delete.
        assertEquals(GroupLeaveSteps.Field.WRITE, GroupLeaveSteps.field(GroupLeaveSteps.State.listed(false)));
        assertEquals(GroupLeaveSteps.DossierEnd.LEAVE, GroupLeaveSteps.dossierEnd(GroupLeaveSteps.State.listed(false)));
        assertEquals(GroupLeaveSteps.Field.LEFT_BAR, GroupLeaveSteps.field(GroupLeaveSteps.State.listed(true)));
        assertEquals(GroupLeaveSteps.DossierEnd.DELETE, GroupLeaveSteps.dossierEnd(GroupLeaveSteps.State.listed(true)));
    }

    private static GroupLeaveSteps.Event event(final String word)
    {
        switch (word)
        {
            case "leave":
                return GroupLeaveSteps.Event.LEAVE;
            case "delete":
                return GroupLeaveSteps.Event.DELETE;
            case "joinAgain":
                return GroupLeaveSteps.Event.JOIN_AGAIN;
            default:
                throw new AssertionError("an event the cases do not have: " + word);
        }
    }

    private static GroupLeaveSteps.Choice choice(final JsonObject step)
    {
        if (!step.has("choice"))
        {
            return GroupLeaveSteps.Choice.CANCEL;
        }
        switch (step.get("choice").getAsString())
        {
            case "keep":
                return GroupLeaveSteps.Choice.KEEP;
            case "delete":
                return GroupLeaveSteps.Choice.DELETE;
            default:
                return GroupLeaveSteps.Choice.CANCEL;
        }
    }

    private static GroupLeaveSteps.Field field(final JsonElement word)
    {
        if (word.isJsonNull())
        {
            return GroupLeaveSteps.Field.NONE;
        }
        return "write".equals(word.getAsString()) ? GroupLeaveSteps.Field.WRITE : GroupLeaveSteps.Field.LEFT_BAR;
    }

    private static GroupLeaveSteps.DossierEnd dossier(final JsonElement word)
    {
        if (word.isJsonNull())
        {
            return GroupLeaveSteps.DossierEnd.NONE;
        }
        return "leave".equals(word.getAsString()) ? GroupLeaveSteps.DossierEnd.LEAVE : GroupLeaveSteps.DossierEnd.DELETE;
    }
}
