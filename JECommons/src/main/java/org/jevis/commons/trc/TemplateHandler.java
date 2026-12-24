/**
 * Copyright (C) JEVis contributors
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JECommons.
 * <p>
 * JECommons is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation in version 3.
 * <p>
 * JECommons is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JECommons. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JECommons is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.commons.trc;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jevis.api.JEVisAttribute;
import org.jevis.api.JEVisFile;
import org.jevis.api.JEVisObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads and writes the JSON of a "Result Calculation Template" ({@link RCTemplate}, attribute "Template File").
 * Moved from the Control Center's {@code plugin.dtrc}.
 */
public class TemplateHandler {
    public static final String TEMPLATE_FILE = "Template File";
    public final static String TYPE = "SimpleDataHandler";
    private static final Logger logger = LogManager.getLogger(TemplateHandler.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private RCTemplate rcTemplate;
    private JEVisObject templateObject;
    private String Title;

    public TemplateHandler() {
        this.mapper.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        this.mapper.configure(DeserializationFeature.ACCEPT_EMPTY_STRING_AS_NULL_OBJECT, true);
        this.mapper.enable(SerializationFeature.INDENT_OUTPUT);
    }

    public RCTemplate getRcTemplate() {
        if (rcTemplate == null && templateObject != null) {

        }

        return rcTemplate;
    }

    public void setRcTemplate(RCTemplate rcTemplate) {
        this.rcTemplate = rcTemplate;
    }

    public String getTitle() {
        return Title;
    }

    public void setTitle(String title) {
        Title = title;
    }

    public void jsonToModel(JsonNode jsonNode) {
        try {
            this.rcTemplate = this.mapper.treeToValue(jsonNode, RCTemplate.class);

            normalize();

            removeOldStyleFormulaInputs();

            createFormulaInputs();

            checkFormulaInputs();
        } catch (JsonProcessingException e) {
            logger.error("Could not parse json model", e);
        }
    }

    /**
     * Replaces lists that are {@code null} in the JSON by empty ones and drops {@code null} entries.
     */
    private void normalize() {
        RCTemplate template = getRcTemplate();
        if (template.getTemplateInputs() == null) template.setTemplateInputs(new ArrayList<>());
        if (template.getTemplateFormulaInputs() == null) template.setTemplateFormulaInputs(new ArrayList<>());
        if (template.getTemplateOutputs() == null) template.setTemplateOutputs(new ArrayList<>());
        if (template.getTemplateFormulas() == null) template.setTemplateFormulas(new ArrayList<>());
        if (template.getIntervalSelectorConfiguration() == null) template.setIntervalSelectorConfiguration(new java.util.HashMap<>());
        template.getTemplateInputs().removeIf(java.util.Objects::isNull);
        template.getTemplateOutputs().removeIf(java.util.Objects::isNull);
        template.getTemplateFormulas().removeIf(java.util.Objects::isNull);
        for (TemplateFormula formula : template.getTemplateFormulas()) {
            if (formula.getInputIds() == null) formula.setInputIds(new ArrayList<>());
            formula.getInputIds().removeIf(java.util.Objects::isNull);
        }
    }

    private void checkFormulaInputs() {

        for (TemplateFormula templateFormula : getRcTemplate().getTemplateFormulas()) {
            List<String> inputIdsToRemove = new ArrayList<>();
            for (String inputId : templateFormula.getInputIds()) {
                boolean found = getRcTemplate().getTemplateFormulas().stream().anyMatch(formula -> inputId.equals(formula.getId()));

                if (!found) {
                    found = getRcTemplate().getTemplateInputs().stream().anyMatch(input -> inputId.equals(input.getId()));
                }

                if (!found) {
                    inputIdsToRemove.add(inputId);
                    logger.debug("Could not find input with Id {} in formula {} with formula of {}. Will be removed on save.", inputId, templateFormula.getName(), templateFormula.getFormula());
                }
            }

            templateFormula.getInputIds().removeAll(inputIdsToRemove);
        }
    }

    private void removeOldStyleFormulaInputs() {
        List<TemplateInput> inputsToRemove = new ArrayList<>();
        for (TemplateInput templateInput : getRcTemplate().getTemplateInputs()) {
            if (InputVariableType.FORMULA.toString().equals(templateInput.getVariableType())) {
                inputsToRemove.add(templateInput);
            }
        }

        getRcTemplate().getTemplateInputs().removeAll(inputsToRemove);
    }

    private void createFormulaInputs() {
        for (TemplateFormula templateFormula : getRcTemplate().getTemplateFormulas()) {
            TemplateInput formulaInput = new TemplateInput();
            formulaInput.setVariableName(templateFormula.getName());
            formulaInput.setTemplateFormula(templateFormula.getId());
            formulaInput.setVariableType(InputVariableType.FORMULA.toString());
            getRcTemplate().getTemplateFormulaInputs().add(formulaInput);
        }
    }

    /**
     * @param json the content of a "Template File"
     * @return the template as the Control Center reads it (old style formula inputs removed, formula inputs created,
     * unknown input ids of the formulas removed); {@code null} if the JSON cannot be parsed
     */
    public static RCTemplate parse(byte[] json) {
        if (json == null || json.length == 0) return null;
        TemplateHandler handler = new TemplateHandler();
        try {
            handler.jsonToModel(handler.mapper.readTree(json));
        } catch (Exception e) {
            logger.error("Could not parse template file", e);
            return null;
        }
        return handler.getRcTemplate();
    }

    public JsonNode toJsonNode() {
        ObjectNode dataHandlerNode = JsonNodeFactory.instance.objectNode();

        ArrayNode templateInputsArrayNode = JsonNodeFactory.instance.arrayNode();
        this.rcTemplate.getTemplateInputs().forEach(templateInput -> {

            ObjectNode inputNode = JsonNodeFactory.instance.objectNode();
            inputNode.put("objectClass", templateInput.getObjectClass());
            inputNode.put("id", templateInput.getId());
            inputNode.put("quantity", templateInput.isQuantity());
            inputNode.put("attributeName", templateInput.getAttributeName());
            inputNode.put("variableName", templateInput.getVariableName());
            inputNode.put("variableType", templateInput.getVariableType());
            inputNode.put("templateFormula", templateInput.getTemplateFormula());
            inputNode.put("dependency", templateInput.getDependency());
            inputNode.put("filter", templateInput.getFilter());
            inputNode.put("group", templateInput.getGroup());
            inputNode.put("timeRestrictionEnabled", templateInput.getTimeRestrictionEnabled());
            inputNode.put("fixedTimeFrame", templateInput.getFixedTimeFrame());
            inputNode.put("reducingTimeFrame", templateInput.getReducingTimeFrame());
            /* only when set, so templates without tariff zones keep their file content */
            if (templateInput.getTariffZone() != null && !templateInput.getTariffZone().isEmpty()) {
                inputNode.put("tariffZone", templateInput.getTariffZone());
            }

            templateInputsArrayNode.add(inputNode);
        });

        ArrayNode templateOutputsArrayNode = JsonNodeFactory.instance.arrayNode();
        this.rcTemplate.getTemplateOutputs().forEach(templateOutput -> {

            ObjectNode outputNode = JsonNodeFactory.instance.objectNode();
            outputNode.put("id", templateOutput.getId());
            outputNode.put("name", templateOutput.getName());
            outputNode.put("nameBold", templateOutput.getNameBold());
            outputNode.put("variableName", templateOutput.getVariableName());
            outputNode.put("tooltip", templateOutput.getTooltip());
            outputNode.put("showTooltip", templateOutput.getShowTooltip());
            outputNode.put("resultBold", templateOutput.getResultBold());
            outputNode.put("unit", templateOutput.getUnit());
            outputNode.put("showLabel", templateOutput.getShowLabel());
            outputNode.put("showAnalysisLink", templateOutput.getShowAnalysisLink());
            outputNode.put("link", templateOutput.getLink());
            outputNode.put("column", templateOutput.getColumn());
            outputNode.put("row", templateOutput.getRow());
            outputNode.put("colSpan", templateOutput.getColSpan());
            outputNode.put("rowSpan", templateOutput.getRowSpan());
            outputNode.put("separator", templateOutput.getSeparator());

            templateOutputsArrayNode.add(outputNode);
        });

        ArrayNode formulasArrayNode = JsonNodeFactory.instance.arrayNode();
        this.rcTemplate.getTemplateFormulas().forEach(templateFormula -> {

            ObjectNode formulaNode = JsonNodeFactory.instance.objectNode();
            formulaNode.put("id", templateFormula.getId());
            formulaNode.put("name", templateFormula.getName());
            formulaNode.put("formula", templateFormula.getFormula());
            formulaNode.put("output", templateFormula.getOutput());
            formulaNode.put("timeRestrictionEnabled", templateFormula.getTimeRestrictionEnabled());
            formulaNode.put("fixedTimeFrame", templateFormula.getFixedTimeFrame());
            formulaNode.put("reducingTimeFrame", templateFormula.getReducingTimeFrame());

            ArrayNode inputIdsArrayNode = JsonNodeFactory.instance.arrayNode();
            templateFormula.getInputIds().forEach(id -> inputIdsArrayNode.add(JsonNodeFactory.instance.textNode(id)));

            formulaNode.set("inputIds", inputIdsArrayNode);

            formulasArrayNode.add(formulaNode);
        });

        ObjectNode intervalConfiguration = mapper.valueToTree(this.rcTemplate.getIntervalSelectorConfiguration());

        dataHandlerNode.set("templateInputs", templateInputsArrayNode);
        dataHandlerNode.set("templateOutputs", templateOutputsArrayNode);
        dataHandlerNode.set("templateFormulas", formulasArrayNode);
        dataHandlerNode.set("intervalSelectorConfiguration", intervalConfiguration);

        dataHandlerNode.set("type", JsonNodeFactory.instance.textNode(TYPE));

        return dataHandlerNode;

    }

    public JEVisObject getTemplateObject() {
        return templateObject;
    }

    public void setTemplateObject(JEVisObject templateObject) {
        this.templateObject = templateObject;
        this.setTitle(templateObject.getName());
        try {
            JEVisAttribute templateFileAttribute = templateObject.getAttribute(TEMPLATE_FILE);
            if (templateFileAttribute.hasSample()) {
                JEVisFile file = templateFileAttribute.getLatestSample().getValueAsFile();
                JsonNode jsonNode = mapper.readTree(file.getBytes());
                jsonToModel(jsonNode);
            }
        } catch (Exception e) {
            logger.error("Could not read template file from object {}", templateObject);
        }
    }
}
