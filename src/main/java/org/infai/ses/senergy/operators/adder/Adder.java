/*
 * Copyright 2018 InfAI (CC SES)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.infai.ses.senergy.operators.adder;

import org.infai.ses.senergy.exceptions.NoValueException;
import org.infai.ses.senergy.operators.BaseOperator;
import org.infai.ses.senergy.operators.FlexInput;
import org.infai.ses.senergy.operators.Helper;
import org.infai.ses.senergy.operators.Message;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;


public class Adder extends BaseOperator {

    private Map<String, Double> map;
    // time of the input the held value of a filter id came from; absent if unknown
    private Map<String, Instant> times;
    private boolean debug;
    private long highTs;

    public Adder(){
        map = new HashMap<>();
        times = new HashMap<>();
        debug = Boolean.parseBoolean(Helper.getEnv("DEBUG", "false"));
    }

    @Override
    public void run(Message message) {
        FlexInput valueInput = message.getFlexInput("value");
        String currentId = valueInput.getCurrentFilterId();
        Instant time = parseTime(message.getInputTime().orElse(null));

        Set<Map.Entry<String, Double>> entries = valueInput.getFilterIdValueMap(Double.class).entrySet();
        for (Map.Entry<String, Double> entr: entries) {
            map.put(entr.getKey(), entr.getValue());
            if (Objects.equals(entr.getKey(), currentId)) {
                if (time != null) {
                    times.put(entr.getKey(), time);
                } else {
                    times.remove(entr.getKey());
                }
            }
        }

        double sum = map.values().stream().mapToDouble(v -> v).sum();

        if (debug) {
            for (Map.Entry<String, Double> entr: map.entrySet()) {
                System.out.println(entr.getKey() + ": " + entr.getValue());
            }
        }

        long currentTs = message.getMessage().getKafkaTimestamp();
        if (currentTs > highTs) {
            highTs = currentTs;
        }
        message.getMessage().setKafkaTimestamp(highTs);
        message.output("sum", sum);
    }

    /**
     * A correction replaces the held value of its input only if it corrects the point that value was taken
     * from; a deletion of that point removes the input from the sum until it reports again. Corrections of
     * earlier points or of points of unknown time are ignored. Nothing is sent.
     */
    @Override
    public void correct(Message message) {
        FlexInput valueInput = message.getFlexInput("value");
        String id = valueInput.getCurrentFilterId();
        Instant time = parseTime(message.getInputTime().orElse(null));
        String info = " of input " + id + " at " + message.getInputTime().orElse("unknown time");
        if (id == null || time == null || !time.equals(times.get(id))) {
            System.out.println("Ignoring correction" + info + ": not the point of the held value");
            return;
        }
        if (message.isDeletion()) {
            map.remove(id);
            times.remove(id);
            System.out.println("Removed held value after deletion" + info);
            return;
        }
        try {
            map.put(id, valueInput.getValue());
            System.out.println("Replaced held value by correction" + info);
        } catch (NoValueException e) {
            System.out.println("Ignoring correction" + info + ": no value");
        }
    }

    private static Instant parseTime(String time) {
        if (time == null) {
            return null;
        }
        try {
            return Instant.parse(time);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    @Override
    public Message configMessage(Message message) {
        message.addFlexInput("value");
        return message;
    }
}
