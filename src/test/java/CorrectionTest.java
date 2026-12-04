/*
 * Copyright 2026 InfAI (CC SES)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *    http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

import org.infai.ses.senergy.models.DeviceMessageModel;
import org.infai.ses.senergy.models.InputMessageModel;
import org.infai.ses.senergy.models.MessageModel;
import org.infai.ses.senergy.operators.Config;
import org.infai.ses.senergy.operators.Helper;
import org.infai.ses.senergy.operators.Message;
import org.infai.ses.senergy.operators.OperatorInterface;
import org.infai.ses.senergy.testing.utils.JSONHelper;
import org.infai.ses.senergy.utils.ConfigProvider;
import org.json.simple.JSONArray;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.infai.ses.senergy.operators.adder.Adder;

public class CorrectionTest {

    private static Message prepared(OperatorInterface operator, String topicName, String json) {
        return prepared(operator, topicName, json, null);
    }

    private static Message prepared(OperatorInterface operator, String topicName, String json, String time) {
        Message message = new Message();
        operator.configMessage(message);
        MessageModel model = new MessageModel();
        DeviceMessageModel deviceMessageModel = JSONHelper.getObjectFromJSONString(json, DeviceMessageModel.class);
        assert deviceMessageModel != null;
        InputMessageModel input = Helper.deviceToInputMessageModel(deviceMessageModel, topicName);
        input.setInputTime(time);
        if (time != null && deviceMessageModel.getCorrection() != null) {
            input.setCorrectionTime(time);
        }
        model.putMessage(topicName, input);
        return message.setMessage(model);
    }

    private static String value(String device, Object v) {
        return "{\"device_id\":\"" + device + "\",\"value\":{\"reading\":{\"value\":" + v + "}}}";
    }

    private static String correction(String device, Object v) {
        return "{\"device_id\":\"" + device + "\",\"value\":" + (v == null ? "null" : "{\"reading\":{\"value\":" + v + "}}")
                + ",\"correction\":{\"source\":\"meter-extractor/jobs/1\"}}";
    }

    private final OperatorInterface op = new Adder();
    private String topic;

    @Before
    public void setUp() throws Exception {
        Config config = new Config(new JSONHelper().parseFile("config.json").toString());
        topic = config.getInputTopicsConfigs().get(0).getName();
        ConfigProvider.setConfig(config);
    }

    private double run(String device, Object v, String time) {
        Message m = prepared(op, topic, value(device, v), time);
        op.run(m);
        return (Double) m.getMessage().getOutputMessage().getAnalytics().get("sum");
    }

    private void correct(String device, Object v, String time) {
        Message m = prepared(op, topic, correction(device, v), time);
        Assert.assertTrue(m.isCorrection());
        op.correct(m);
        Assert.assertNull(m.getMessage().getOutputMessage().getCorrection());
        Assert.assertTrue(m.getMessage().getOutputMessage().getAnalytics().isEmpty());
    }

    @Test
    public void correctionOfLastPointReplacesHeldValue() {
        Assert.assertEquals(10.0, run("1", 10, "2020-01-01T00:01:00Z"), 0.0);
        Assert.assertEquals(15.0, run("2", 5, "2020-01-01T00:02:00Z"), 0.0);
        correct("2", 8, "2020-01-01T00:02:00Z");
        Assert.assertEquals(18.0, run("1", 10, "2020-01-01T00:03:00Z"), 0.0);
    }

    @Test
    public void correctionOfEarlierPointIsIgnored() {
        run("1", 10, "2020-01-01T00:01:00Z");
        run("2", 5, "2020-01-01T00:02:00Z");
        correct("2", 8, "2020-01-01T00:01:30Z");
        correct("1", 99, "2020-01-01T00:00:30Z");
        Assert.assertEquals(15.0, run("2", 5, "2020-01-01T00:03:00Z"), 0.0);
    }

    @Test
    public void correctionWithoutKnownTimeIsIgnored() {
        run("1", 10, null);
        correct("1", 99, "2020-01-01T00:01:00Z");
        Assert.assertEquals(10.0, run("1", 10, "2020-01-01T00:02:00Z"), 0.0);
    }

    @Test
    public void deletionOfLastPointRemovesTheInputUntilItReports() {
        run("1", 10, "2020-01-01T00:01:00Z");
        run("2", 5, "2020-01-01T00:02:00Z");
        correct("2", null, "2020-01-01T00:02:00Z");
        Assert.assertEquals(10.0, run("1", 10, "2020-01-01T00:03:00Z"), 0.0);
        Assert.assertEquals(11.0, run("2", 1, "2020-01-01T00:04:00Z"), 0.0);
    }

    @Test
    public void deletionOfEarlierPointIsIgnored() {
        run("1", 10, "2020-01-01T00:01:00Z");
        run("2", 5, "2020-01-01T00:02:00Z");
        correct("2", null, "2020-01-01T00:01:30Z");
        Assert.assertEquals(15.0, run("1", 10, "2020-01-01T00:03:00Z"), 0.0);
    }

    /**
     * A correction sends nothing and leaves the state alone where it does not hit the held point: the run
     * after it gives what an operator that never saw the correction gives.
     */
    @Test
    public void correctionIsIgnoredAndLeavesStateUntouched() throws Exception {
        JSONArray messages = new JSONHelper().parseFile("messages.json");
        OperatorInterface plain = new Adder();
        OperatorInterface corrected = new Adder();
        for (int i = 0; i < messages.size(); i++) {
            if (i == 2) {
                Message correction = prepared(corrected, topic, "{\"device_id\":\"2\",\"value\":{\"reading\":{\"value\":100}},\"correction\":{\"previous\":{\"reading\":{\"value\":18}},\"source\":\"meter-extractor/jobs/1\"}}");
                Assert.assertTrue(correction.isCorrection());
                corrected.correct(correction);
                Assert.assertNull(correction.getMessage().getOutputMessage().getCorrection());
                Assert.assertTrue(correction.getMessage().getOutputMessage().getAnalytics().isEmpty());
            }
            Message a = prepared(plain, topic, messages.get(i).toString());
            Message b = prepared(corrected, topic, messages.get(i).toString());
            plain.run(a);
            corrected.run(b);
            Assert.assertEquals("message " + i, a.getMessage().getOutputMessage().getAnalytics(), b.getMessage().getOutputMessage().getAnalytics());
        }
    }
}
