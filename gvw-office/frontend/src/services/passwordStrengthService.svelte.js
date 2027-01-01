import { ZxcvbnFactory } from "@zxcvbn-ts/core";

import * as common from "@zxcvbn-ts/language-common";
import * as german from "@zxcvbn-ts/language-de";
import * as english from "@zxcvbn-ts/language-en";

const options = {
    translations: german.translations,
    graphs: common.adjacencyGraphs,
    dictionary: {
        ...common.dictionary,
        ...german.dictionary,
        ...english.dictionary,
    },
    useLevenshteinDistance: true,
    levenshteinThreshold: 2
};

const zxcvbn = new ZxcvbnFactory(options);

export function calculatePasswordStrength(password, userInputs = []) {
    return zxcvbn.check(password, userInputs);
}